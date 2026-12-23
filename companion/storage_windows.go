package main

import (
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"unsafe"

	"golang.org/x/sys/windows"
)

func cryptPayload(b []byte, encrypt bool) ([]byte, error) {
	if len(b) == 0 || len(b) > 65536 {
		return nil, errors.New("bad credential data")
	}
	in := windows.DataBlob{Size: uint32(len(b)), Data: &b[0]}
	var out windows.DataBlob
	var err error
	if encrypt {
		err = windows.CryptProtectData(&in, nil, nil, 0, nil, windows.CRYPTPROTECT_UI_FORBIDDEN, &out)
	} else {
		err = windows.CryptUnprotectData(&in, nil, nil, 0, nil, windows.CRYPTPROTECT_UI_FORBIDDEN, &out)
	}
	if err != nil {
		return nil, err
	}
	defer windows.LocalFree(windows.Handle(unsafe.Pointer(out.Data)))
	data := unsafe.Slice(out.Data, int(out.Size))
	defer clear(data)
	return append([]byte{}, data...), nil
}

func identityFile() (string, error) {
	home, err := windows.KnownFolderPath(windows.FOLDERID_LocalAppData, 0)
	if err != nil {
		return "", err
	}
	return filepath.Join(home, "AgentScreen", "pairing.dat"), nil
}

func loadIdentity(path string) (identity, error) {
	var id identity
	b, err := os.ReadFile(path)
	if err != nil {
		return id, err
	}
	b, err = cryptPayload(b, false)
	if err != nil {
		return id, err
	}
	defer clear(b)
	if err = json.Unmarshal(b, &id); err != nil {
		return id, err
	}
	_, err = id.certificate()
	return id, err
}

// Older versions saved both leases together. Keep the certificate, token,
// privacy and radio settings intact when returning to automatic selection.
func (id *identity) upgradeWiFi(path string) error {
	if id.LegacyPhoneIP == "" {
		return nil
	}
	id.LegacyPhoneIP = ""
	id.Preferred = ""
	return saveIdentity(path, *id)
}

func saveIdentity(path string, id identity) error {
	data, err := json.Marshal(id)
	if err != nil {
		return err
	}
	defer clear(data)
	protected, err := cryptPayload(data, true)
	if err != nil {
		return err
	}
	if err = os.MkdirAll(filepath.Dir(path), 0700); err != nil {
		return err
	}
	tmp, err := os.CreateTemp(filepath.Dir(path), ".pairing-*")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	if _, err = tmp.Write(protected); err == nil {
		err = tmp.Sync()
	}
	closeErr := tmp.Close()
	if err != nil {
		return err
	}
	if closeErr != nil {
		return closeErr
	}
	return os.Rename(tmp.Name(), path)
}

// Prefer the CLI next to an already running Glance window for custom install paths.
func runningGlanceCLI() string {
	h, e := windows.CreateToolhelp32Snapshot(windows.TH32CS_SNAPPROCESS, 0)
	if e != nil {
		return ""
	}
	defer windows.CloseHandle(h)
	var p windows.ProcessEntry32
	p.Size = uint32(unsafe.Sizeof(p))
	for err := windows.Process32First(h, &p); err == nil; err = windows.Process32Next(h, &p) {
		if !strings.EqualFold(windows.UTF16ToString(p.ExeFile[:]), "glance-desktop.exe") {
			continue
		}
		proc, e := windows.OpenProcess(windows.PROCESS_QUERY_LIMITED_INFORMATION, false, p.ProcessID)
		if e != nil {
			continue
		}
		b := make([]uint16, 32768)
		n := uint32(len(b))
		e = windows.QueryFullProcessImageName(proc, 0, &b[0], &n)
		windows.CloseHandle(proc)
		if e == nil {
			return filepath.Join(filepath.Dir(windows.UTF16ToString(b[:n])), "glance.exe")
		}
	}
	return ""
}
