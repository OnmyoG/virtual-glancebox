package main

import (
	"bytes"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

func TestVirtualProfileLifecycle(t *testing.T) {
	physical := `{"id":"glance-123456","key":"test credential","url":"http://test.invalid","work_cycle":[{"page":"desk","minutes":7}],"extra":  1872349274138739111}`
	for _, initial := range []string{`{}`, `{"paused":false}`, `{"devices":[]}`, `{ "paused":false,"devices":[` + physical + `],"other":77}`} {
		dir := t.TempDir()
		file := filepath.Join(dir, "config.json")
		backup := filepath.Join(dir, "glance-before-change.dpapi")
		if err := os.WriteFile(file, []byte(initial), 0600); err != nil {
			t.Fatal(err)
		}
		if err := installProfile(file, dir, true); err != nil {
			t.Fatal(err)
		}
		saved, _ := os.ReadFile(backup)
		raw, err := cryptPayload(saved, false)
		if err != nil || string(raw) != initial || bytes.Contains(saved, []byte("test credential")) {
			t.Fatal("invalid rollback copy")
		}
		added, _ := readConfig(file)
		if !bytes.Contains(added, []byte(newProfile)) || (bytes.Contains(raw, []byte(physical)) && !bytes.Contains(added, []byte(physical))) {
			t.Fatal("damaged physical screen")
		}
		cache := &configCache{path: file}
		ds := cache.read()
		if len(ds) == 0 || !ds[len(ds)-1].virtual() {
			t.Fatal("missing phone profile")
		}
		if err := installProfile(file, dir, true); err != nil {
			t.Fatal(err)
		}
		again, _ := readConfig(file)
		if !bytes.Equal(added, again) {
			t.Fatal("duplicate profile")
		}
		if err := installProfile(file, dir, false); err != nil {
			t.Fatal(err)
		}
		removed, _ := readConfig(file)
		if bytes.Contains(removed, []byte(phoneProfileID)) || bytes.Contains(added, []byte(physical)) && !bytes.Contains(removed, []byte(physical)) {
			t.Fatal("wrong removal")
		}
	}
	for _, bad := range []string{`[]`, `{"devices":null}`, `{"devices":[],"devices":[]}`, `{"devices":[{"id":"agent-screen-android","key":"protected"}]}`, `{"devices":[{"id":"agent-screen-android","url":"http://127.0.0.1:0","key":"protected"}]}`} {
		if _, err := editProfile([]byte(bad), true); err == nil {
			t.Fatal("accepted unsafe change")
		}
	}
}

func TestPhoneScreenProjection(t *testing.T) {
	var g glanceState
	raw := `{"devices":[{"id":"real","work_now":"desk","standby_now":"garden","key":"secret"},{"id":"agent-screen-android","work_now":"buoys","standby_now":"quota"}],"load":{"cpu":[-5,40.5,111],"mem":[75]},"quota":{"off":true,"week":{"used":33,"left":3700,"plan":"do-not-export"}},"sessions":[{"id":"private","state":"working","title":"sample"}]}`
	if err := json.Unmarshal([]byte(raw), &g); err != nil {
		t.Fatal(err)
	}
	state := sanitize(g, []byte("test"), false)
	sc := state.Screen
	if sc.Source != "phone" || sc.Work != "buoys" || sc.Idle != "quota" || sc.Used != nil || len(sc.CPU) != 3 || sc.CPU[1] != 41 || sc.CPU[2] != 100 {
		t.Fatal(sc)
	}
	rawSnap, _ := json.Marshal(state)
	for _, s := range []string{"secret", "do-not-export", "agent-screen-android", "private"} {
		if bytes.Contains(rawSnap, []byte(s)) {
			t.Error("leaked", s)
		}
	}
	g.Quota = json.RawMessage(`{"week":{"used":38,"left":7200}}`)
	g.Settings = []deviceSettings{{ID: phoneProfileID, URL: phoneProfileURL, Hidden: true, Remaining: "left"}}
	hidden := sanitize(g, nil, false)
	if len(hidden.Sessions) != 0 || !hidden.Screen.Hidden || *hidden.Screen.Used != 38 || !hidden.Screen.Remaining || hidden.Screen.ResetHours != 2 {
		t.Fatal("display settings were ignored")
	}
	g.Settings = nil
	g.Devices = g.Devices[:1]
	g.Today = json.RawMessage(`[{"minutes":45,"done":7},{"minutes":22,"done":8}]`)
	mirrored := g.screen()
	if mirrored.Source != "mirror" || mirrored.Idle != "garden" || mirrored.Work != "desk" || mirrored.Done != 15 || mirrored.Minutes != 67 {
		t.Fatal("mirror or daily activity broken")
	}
	g.Devices = nil
	if g.screen().Source != "default" {
		t.Fatal("no-device fallback broken")
	}
}
