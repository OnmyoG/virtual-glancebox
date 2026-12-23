package main

import (
	"context"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
	"time"

	"github.com/skip2/go-qrcode"
)

// Optional real protocol cross-check with the Android project's own Pairing
// class and ZXing, pointed at an ephemeral server with a synthetic session.
func TestPhoneClient(t *testing.T) {
	jar := os.Getenv("AGENT_SCREEN_ZXING")
	if jar == "" {
		t.Skip("set AGENT_SCREEN_ZXING to the ZXing core jar for the phone integration test")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 45*time.Second)
	defer cancel()
	dir := t.TempDir()
	run := func(exe string, args ...string) {
		t.Helper()
		cmd := exec.CommandContext(ctx, exe, args...)
		cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
		out, err := cmd.CombinedOutput()
		if err != nil {
			t.Fatalf("%s: %v\n%s", exe, err, out)
		}
		if len(out) > 0 {
			t.Logf("%s", out)
		}
	}
	run("javac", "-encoding", "UTF-8", "-cp", jar, "-d", dir,
		"../app/src/main/java/show/agent/screen/Pairing.java", "../app/src/main/java/show/agent/screen/TlsPipe.java",
		"testdata/PhoneProbe.java", "testdata/RadioProbe.java")
	id, err := newIdentity()
	if err != nil {
		t.Fatal(err)
	}
	m := &monitor{salt: id.IDSalt}
	sample := glanceState{Sessions: []inputRow{{session: session{ID: "test", Source: "codex", State: "working", Title: "示例项目"}}}}
	m.publish(sample, nil)
	a := desktop{cfg: options{ip: "127.0.0.1", port: 0}, monitor: m, id: id}
	a.checkNetwork()
	defer a.stopLink()
	if a.phone == nil {
		t.Fatal("unable to bind test listener")
	}
	a.tick()
	args := []string{"-Djava.awt.headless=true", "-cp", dir + string(os.PathListSeparator) + jar, "show.agent.screen.PhoneProbe"}
	campusArgs := append(append([]string{}, args...), "--campus")
	campus := a.ui
	campus.ip = "30.31.68.71:58768"
	// A fixed loopback-only test route lets Android's real HTTPS client use
	// the numeric WLAN host from the QR without contacting a real device.
	testRoute := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodConnect || r.Host != campus.ip {
			http.Error(w, "unexpected test destination", http.StatusForbidden)
			return
		}
		pc, err := net.DialTimeout("tcp4", a.phone.address, time.Second)
		if err != nil {
			http.Error(w, "test endpoint unavailable", http.StatusServiceUnavailable)
			return
		}
		defer pc.Close()
		c, buf, err := w.(http.Hijacker).Hijack()
		if err != nil {
			return
		}
		defer c.Close()
		c.SetDeadline(time.Now().Add(15 * time.Second))
		pc.SetDeadline(time.Now().Add(15 * time.Second))
		if _, err = io.WriteString(c, "HTTP/1.1 200 Connection Established\r\n\r\n"); err != nil {
			return
		}
		go func() { io.Copy(pc, buf.Reader); pc.Close() }()
		io.Copy(c, pc)
	}))
	defer testRoute.Close()
	wire, e := net.Listen("tcp4", "127.0.0.1:0")
	if e != nil {
		t.Fatal(e)
	}
	service, e := newRadioService(wire, "001122AABBCC", id, m)
	if e != nil {
		t.Fatal(e)
	}
	defer service.close()
	dualPath := filepath.Join(dir, "dual.png")
	if e = qrcode.WriteFile(id.dualCode(campus.ip, service.mac), qrcode.Medium, 512, dualPath); e != nil {
		t.Fatal(e)
	}
	campusArgs = append(campusArgs, fmt.Sprint(testRoute.Listener.Addr().(*net.TCPAddr).Port), dualPath)
	radioArgs := append([]string{}, args...)
	radioArgs[len(radioArgs)-1] = "show.agent.screen.RadioProbe"
	go func() {
		ticker := time.NewTicker(time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				m.publish(sample, nil)
			}
		}
	}()
	run("java", append(radioArgs, strings.Split(wire.Addr().String(), ":")[1], dualPath)...)
	if !service.connected() {
		t.Fatal("Bluetooth client did not authenticate")
	}
	t.Log("Bluetooth application protocol checked over an isolated byte stream")
	code, err := qrcode.New(id.pairing(campus.ip), qrcode.Medium)
	if err != nil {
		t.Fatal(err)
	}
	campus.qr = code.Bitmap()
	for _, percent := range []int{100, 125, 150, 175, 200} {
		c, err := newCanvas(windowWidth*percent/100, windowHeight*percent/100)
		if err != nil {
			t.Fatal(err)
		}
		a.ui.draw(c)
		path := filepath.Join(dir, fmt.Sprintf("probe-%d.png", percent))
		savePNG(t, c, path)
		campus.draw(c)
		campusPath := filepath.Join(dir, fmt.Sprintf("campus-%d.png", percent))
		savePNG(t, c, campusPath)
		campusArgs = append(campusArgs, campusPath)
		c.close()
		args = append(args, path)
	}
	run("java", campusArgs...)
	run("java", args...)
}
