package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"io"
	"os"
	"path/filepath"
	"strings"
	"time"
	"unsafe"

	"golang.org/x/sys/windows"
)

// Glance 0.4 stores its screen-specific theme selections locally, even for
// offline panels. A software profile is deliberately not a hardware pairing.
// Port 0 has no listener. There is no device key and no forwarding of hardware
// traffic, firmware, USB or pairing requests to the phone.
const phoneProfileID = "agent-screen-android"
const phoneProfileURL = "http://127.0.0.1:0"
const newProfile = `{"id":"agent-screen-android","name":"手机小组件","url":"http://127.0.0.1:0","standby":"tank","work":"fireflies"}`

var badConfig = errors.New("无法识别 Glance 设置，请先启动 Glance。原文件未改动。")
var conflictConfig = errors.New("Glance 设置正在变更，请稍后重试。")
var occupiedProfile = errors.New("这个小屏标识已被其他设备使用，已保留原设置。")

func replaceFile(name, next *uint16) error {
	r, _, err := windows.NewLazySystemDLL("kernel32.dll").NewProc("ReplaceFileW").Call(
		uintptr(unsafe.Pointer(name)), uintptr(unsafe.Pointer(next)), 0, 0, 0, 0)
	if r == 0 {
		return err
	}
	return nil
}

func glanceSettingsFile() string {
	dir := os.Getenv("GLANCE_HOME")
	if dir == "" {
		home, err := os.UserHomeDir()
		if err != nil {
			return ""
		}
		dir = filepath.Join(home, ".config", "glance")
	}
	if !filepath.IsAbs(dir) {
		return ""
	}
	return filepath.Join(dir, "config.json")
}

// Decode only presentation settings. No existing hardware credential is used,
// exported or logged. On disk, entries other than this profile stay byte-identical.
type deviceSettings struct {
	ID        string `json:"id"`
	URL       string `json:"url"`
	Work      string `json:"work"`
	Standby   string `json:"standby"`
	Hidden    bool   `json:"hide_agents"`
	Remaining string `json:"quota_show"`
	Provider  string `json:"quota_provider"`
}

func (d deviceSettings) virtual() bool { return d.ID == phoneProfileID && d.URL == phoneProfileURL }

func readConfig(path string) ([]byte, error) {
	stat, err := os.Lstat(path)
	if err != nil || !stat.Mode().IsRegular() || stat.Size() > 2<<20 {
		return nil, badConfig
	}
	b, err := os.ReadFile(path)
	if err != nil || !json.Valid(b) {
		return nil, badConfig
	}
	return b, nil
}

// Find just the "devices" array. Reject duplicate keys or ambiguous structures
// rather than silently removing a device or normalizing unrelated settings.
func editProfile(b []byte, add bool) ([]byte, error) {
	dec := json.NewDecoder(bytes.NewReader(b))
	if tok, err := dec.Token(); err != nil || tok != json.Delim('{') {
		return nil, badConfig
	}
	start, end := -1, -1
	known := map[string]bool{}
	for dec.More() {
		tok, err := dec.Token()
		s, ok := tok.(string)
		if err != nil || !ok || known[s] {
			return nil, badConfig
		}
		known[s] = true
		var value json.RawMessage
		if dec.Decode(&value) != nil {
			return nil, badConfig
		}
		if s == "devices" {
			end = int(dec.InputOffset())
			start = end - len(value)
		}
	}
	closing := int(dec.InputOffset())
	if tok, err := dec.Token(); err != nil || tok != json.Delim('}') {
		return nil, badConfig
	}
	if _, err := dec.Token(); err != io.EOF {
		return nil, badConfig
	}
	if start < 0 {
		if !add {
			return b, nil
		}
		prefix := `"devices":[`
		if len(known) > 0 {
			prefix = "," + prefix
		}
		return bytes.Join([][]byte{b[:closing], []byte(prefix + newProfile + "]"), b[closing:]}, nil), nil
	}
	devices := b[start:end]
	if len(devices) < 2 || devices[0] != '[' {
		return nil, badConfig
	}
	var entries []json.RawMessage
	if json.Unmarshal(devices, &entries) != nil {
		return nil, badConfig
	}
	found := -1
	for i, row := range entries {
		var d deviceSettings
		if json.Unmarshal(row, &d) != nil || d.ID == "" {
			return nil, badConfig
		}
		if d.ID != phoneProfileID {
			continue
		}
		var fields map[string]json.RawMessage
		if json.Unmarshal(row, &fields) != nil || found >= 0 || !d.virtual() || fields["key"] != nil || fields["did"] != nil {
			return nil, occupiedProfile
		}
		found = i
	}
	if add == (found >= 0) {
		return b, nil
	}
	parts := [][]byte{}
	for i, row := range entries {
		if i != found {
			parts = append(parts, []byte(row))
		}
	}
	if add {
		parts = append(parts, []byte(newProfile))
	}
	return bytes.Join([][]byte{b[:start+1], bytes.Join(parts, []byte(",\n    ")), b[end-1:]}, nil), nil
}

func writeLocalFile(dir string, b []byte) (path string, err error) {
	f, err := os.CreateTemp(dir, ".agent-screen-*")
	if err != nil {
		return "", err
	}
	path = f.Name()
	if _, err = f.Write(b); err == nil {
		err = f.Sync()
	}
	if e := f.Close(); err == nil {
		err = e
	}
	if err != nil {
		os.Remove(path)
		return "", err
	}
	return path, nil
}
func changePhoneProfile(identityPath string, add bool) error {
	return installProfile(glanceSettingsFile(), filepath.Dir(identityPath), add)
}

func installProfile(path, backupDir string, add bool) error {
	b, err := readConfig(path)
	if err != nil {
		return err
	}
	defer clear(b)
	updated, err := editProfile(b, add)
	if err != nil || bytes.Equal(b, updated) {
		return err
	}
	defer clear(updated)
	if !json.Valid(updated) {
		return badConfig
	}
	// Keep a private rollback copy, protected by the Windows account, outside
	// Glance and the release bundle. Do not record its contents in logs.
	protected, err := cryptPayload(b, true)
	if err != nil {
		return errors.New("未能加密备份，未修改 Glance。")
	}
	if err = os.MkdirAll(backupDir, 0700); err != nil {
		return err
	}
	backup, err := writeLocalFile(backupDir, protected)
	if err != nil {
		return err
	}
	defer os.Remove(backup)
	if err = os.Rename(backup, filepath.Join(backupDir, "glance-before-change.dpapi")); err != nil {
		return err
	}
	tmp, err := writeLocalFile(filepath.Dir(path), updated)
	if err != nil {
		return err
	}
	defer os.Remove(tmp)
	// Deny writers during the final verification. Never write back a stale copy.
	ptr, e := windows.UTF16PtrFromString(path)
	if e != nil {
		return e
	}
	h, e := windows.CreateFile(ptr, windows.GENERIC_READ, windows.FILE_SHARE_READ|windows.FILE_SHARE_DELETE, nil, windows.OPEN_EXISTING, windows.FILE_ATTRIBUTE_NORMAL, 0)
	if e != nil {
		return conflictConfig
	}
	f := os.NewFile(uintptr(h), path)
	defer f.Close()
	current, e := io.ReadAll(io.LimitReader(f, int64(len(b))+1))
	defer clear(current)
	if e != nil || !bytes.Equal(b, current) {
		return conflictConfig
	}
	file, e := f.Stat()
	actual, e2 := os.Stat(path)
	if e != nil || e2 != nil || !os.SameFile(file, actual) {
		return conflictConfig
	}
	// ReplaceFile preserves the existing Glance config ACL.
	temp, e := windows.UTF16PtrFromString(tmp)
	if e != nil {
		return e
	}
	return replaceFile(ptr, temp)
}

type configCache struct {
	path    string
	size    int64
	updated time.Time
	prefs   []deviceSettings
}

func (c *configCache) read() []deviceSettings {
	if strings.TrimSpace(c.path) == "" {
		return nil
	}
	st, e := os.Lstat(c.path)
	if e != nil || !st.Mode().IsRegular() {
		return nil
	}
	if st.ModTime() == c.updated && st.Size() == c.size {
		return c.prefs
	}
	b, e := readConfig(c.path)
	if e != nil {
		return nil
	}
	defer clear(b)
	var cfg struct {
		Devices []deviceSettings `json:"devices"`
	}
	if json.Unmarshal(b, &cfg) != nil {
		return nil
	}
	c.updated = st.ModTime()
	c.size = st.Size()
	c.prefs = cfg.Devices
	return c.prefs
}
