package main

// These tests opt into the installed desktop program only with a fresh,
// isolated profile. No hardware/display secrets, hooks or existing accounts.
import (
	"context"
	"encoding/json"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
	"time"

	"github.com/skip2/go-qrcode"
)

type isolatedDesktop struct {
	enc   *json.Encoder
	dec   *json.Decoder
	cache configCache
	t     *testing.T
}

func launchIsolatedDesktop(t *testing.T) *isolatedDesktop {
	t.Helper()
	cli := locateGlance("")
	if cli == "" {
		t.Fatal("Glance is not installed")
	}
	dir := t.TempDir()
	file := filepath.Join(dir, "config.json")
	prep := []byte(`{"devices":[{"id":"glance-111111","url":"http://127.0.0.1:0","work":"card","standby":"sky"}]}`)
	if err := os.WriteFile(file, prep, 0600); err != nil {
		t.Fatal(err)
	}
	if err := installProfile(file, dir, true); err != nil {
		t.Fatal(err)
	}
	cmd := exec.Command(cli, "desktop")
	cmd.Dir = dir
	cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
	cmd.Env = append(os.Environ(), "GLANCE_HOME="+dir, "USERPROFILE="+dir, "HOME="+dir, "APPDATA="+dir, "LOCALAPPDATA="+dir, "XDG_CONFIG_HOME="+dir)
	in, e := cmd.StdinPipe()
	if e != nil {
		t.Fatal(e)
	}
	out, e := cmd.StdoutPipe()
	if e != nil {
		t.Fatal(e)
	}
	if e = cmd.Start(); e != nil {
		t.Fatal(e)
	}
	t.Cleanup(func() { in.Close(); cmd.Wait() })
	lab := &isolatedDesktop{json.NewEncoder(in), json.NewDecoder(out), configCache{path: file}, t}
	lab.status()
	return lab
}
func (d *isolatedDesktop) call(method string, params map[string]any) json.RawMessage {
	d.t.Helper()
	if params == nil {
		params = map[string]any{}
	}
	params["device"] = phoneProfileID
	if e := d.enc.Encode(map[string]any{"method": method, "params": params}); e != nil {
		d.t.Fatal(e)
	}
	var reply struct {
		Error  string
		Result json.RawMessage
	}
	if err := d.dec.Decode(&reply); err != nil {
		d.t.Fatal(err)
	}
	if reply.Error != "" {
		d.t.Fatalf("desktop %s: %s", method, reply.Error)
	}
	return reply.Result
}

func (d *isolatedDesktop) status() glanceState {
	d.t.Helper()
	var s glanceState
	if err := json.Unmarshal(d.call("status", nil), &s); err != nil {
		d.t.Fatal(err)
	}
	if len(s.Devices) != 2 || s.Devices[0].ID != "glance-111111" || s.Devices[1].ID != phoneProfileID {
		d.t.Fatal("not the isolated display list")
	}
	s.Settings = d.cache.read()
	if len(s.Settings) != 2 || s.Settings[0].Work != "card" || s.Settings[0].Standby != "sky" {
		d.t.Fatal("changes escaped the virtual profile")
	}
	s.Sessions = nil
	return s
}
func (d *isolatedDesktop) themes(work, idle string, shown bool) {
	d.call("work_set", map[string]any{"scene": work})
	d.call("standby_set", map[string]any{"style": idle})
	d.call("agents_shown", map[string]any{"shown": shown})
}
func TestGlanceThemeContract(t *testing.T) {
	if os.Getenv("AGENT_SCREEN_GLANCE_THEMES") != "1" {
		t.Skip("opt-in native Glance 0.4.0 integration")
	}
	lab := launchIsolatedDesktop(t)
	for w := range workNames {
		lab.call("work_set", map[string]any{"scene": w})
		s := lab.status()
		if sc := s.screen(); sc.Work != w || sc.Source != "phone" {
			t.Fatalf("work %s -> %s", w, sc.Work)
		}
	}
	for v := range standbyNames {
		lab.call("standby_set", map[string]any{"style": v})
		s := lab.status()
		if sc := s.screen(); sc.Idle != v || sc.Source != "phone" {
			t.Fatalf("idle %s -> %s", v, sc.Idle)
		}
	}
	lab.themes("desk", "garden", false)
	s := lab.status()
	if !s.screen().Hidden {
		t.Fatal("Glance hide toggle failed")
	}
	for _, group := range []string{"standby", "work"} {
		pages := []map[string]any{{"page": "garden", "minutes": 1}, {"page": "tank", "minutes": 1}}
		if group == "work" {
			pages = []map[string]any{{"page": "buoys", "minutes": 1}, {"page": "sand", "minutes": 1}}
		}
		lab.call("cycle_set", map[string]any{"group": group, "pages": pages, "on": true})
	}
	time.Sleep(2200 * time.Millisecond)
	s = lab.status()
	sc := s.screen()
	if (sc.Work != "buoys" && sc.Work != "sand") || (sc.Idle != "garden" && sc.Idle != "tank") {
		t.Fatal("active carousel step not observed", sc.Work, sc.Idle)
	}
	port, err := os.ReadFile(filepath.Join(filepath.Dir(lab.cache.path), "console.port"))
	if err != nil {
		t.Fatal(err)
	}
	client := newGlanceClient()
	defer client.CloseIdleConnections()
	raw, err := fetchState(context.Background(), client, "http://127.0.0.1:"+strings.TrimSpace(string(port)))
	if err != nil {
		t.Fatal(err)
	}
	raw.Settings = lab.cache.read()
	sc = raw.screen()
	if (sc.Work != "buoys" && sc.Work != "sand") || (sc.Idle != "garden" && sc.Idle != "tank") || !sc.Hidden {
		t.Fatal("the real /api/state projection lost a native desktop setting", sc.Work, sc.Idle)
	}
	t.Log("10 work and 10 standby themes, hide toggle and both carousels applied independently")
}

func TestAndroidRadioLab(t *testing.T) {
	dir := os.Getenv("AGENT_SCREEN_DUAL_AVD")
	if dir == "" {
		t.Skip("requires the two isolated test emulators")
	}
	mac := os.Getenv("AGENT_SCREEN_AVD_MAC")
	if !radioPattern.MatchString(mac) {
		t.Fatal("invalid emulator MAC")
	}
	lab := launchIsolatedDesktop(t)
	id, e := newIdentity()
	if e != nil {
		t.Fatal(e)
	}
	m := &monitor{salt: id.IDSalt}
	wire, e := net.Listen("tcp4", "127.0.0.1:58771")
	if e != nil {
		t.Fatal(e)
	}
	radio, e := newRadioService(wire, mac, id, m)
	if e != nil {
		t.Fatal(e)
	}
	defer radio.close()
	l, e := openLink("127.0.0.1", 58772, id, m)
	if e != nil {
		t.Fatal(e)
	}
	defer l.close()
	codes := map[string]string{"radio": id.dualCode("", mac), "lan": id.pairing(l.address), "auto": id.dualCode("127.0.0.1:1", mac), "both": id.dualCode(l.address, mac)}
	for name, code := range codes {
		path := filepath.Join(dir, name+".code")
		if err := os.WriteFile(path, []byte(code), 0600); err != nil {
			t.Fatal(err)
		}
		defer os.Remove(path)
	}
	qrPath := filepath.Join(dir, "lab-qr.png")
	if e = qrcode.WriteFile(codes["both"], qrcode.Medium, 400, qrPath); e != nil {
		t.Fatal(e)
	}
	defer os.Remove(qrPath)
	mode := filepath.Join(dir, "display.txt")
	previous := ""
	tick := time.NewTicker(time.Second)
	defer tick.Stop()
	for range tick.C {
		b, e := os.ReadFile(mode)
		if os.IsNotExist(e) {
			return
		}
		f := strings.Fields(string(b))
		if e != nil || len(f) != 3 || workNames[f[0]] == "" || standbyNames[f[1]] == "" {
			continue
		}
		if previous != string(b) {
			lab.themes(f[0], f[1], f[2] != "hide")
			previous = string(b)
			t.Log("Desktop →", f[0], f[1], f[2])
		}
		data := lab.status()
		data.Today = json.RawMessage(`[{"minutes":112,"done":5}]`)
		if f[2] != "idle" {
			data.Sessions = []inputRow{
				{session: session{ID: "1", Source: "codex", State: "working", Title: "完善小屏动画", Elapsed: 368, Total: 8, Completed: 5}},
				{session: session{ID: "2", Source: "claude", State: "working", Title: "检查桌面布局", Elapsed: 722}},
				{session: session{ID: "3", Source: "gemini", State: "done", Title: "整理发布说明", Elapsed: 1206, Age: 71}},
			}
			if f[2] == "wait" {
				data.Sessions[1].State = "waiting"
				data.Sessions[1].Detail = "是否运行界面测试？"
			}
		}
		m.publish(data, nil)
	}
}
