package main

import (
	"errors"
	"image"
	"image/color"
	"image/draw"
	"image/png"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/skip2/go-qrcode"
)

// Optional local end-to-end fixture. No Glance process or real session data is needed.
// Set AGENT_SCREEN_AVD_DIR to a private working directory with a mode.txt in it.
// Removing mode.txt ends the fixture and disposes of both the QR and credentials.
func TestAVDFixture(t *testing.T) {
	dir := os.Getenv("AGENT_SCREEN_AVD_DIR")
	if dir == "" {
		t.Skip("set AGENT_SCREEN_AVD_DIR for the loopback Android fixture")
	}
	mode := filepath.Join(dir, "mode.txt")
	if _, e := os.Stat(mode); e != nil {
		t.Fatal(e)
	}
	id, e := newIdentity()
	if e != nil {
		t.Fatal(e)
	}
	m := &monitor{salt: id.IDSalt}
	pc, e := openLink("127.0.0.1", 58769, id, m)
	if e != nil {
		t.Fatal(e)
	}
	defer pc.close()
	code := id.pairing(pc.address)
	if os.Getenv("AGENT_SCREEN_AVD_DUAL") == "1" {
		// The scanner should connect over Wi-Fi without needing permission
		// or attempting to reach this synthetic second transport.
		code = id.dualCode(pc.address, "001122AABBCC")
	}
	q, err := qrcode.New(code, qrcode.Medium)
	if err != nil {
		t.Fatal(err)
	}
	img := image.NewRGBA(image.Rect(0, 0, 1024, 1024))
	draw.Draw(img, img.Bounds(), image.NewUniform(color.Gray{Y: 246}), image.Point{}, draw.Src)
	// Emulator 37's landscape imagefile camera crops the portrait source before rotating.
	draw.Draw(img, image.Rect(80, 387, 330, 637), q.Image(250), image.Point{}, draw.Src)
	path := filepath.Join(dir, "avd.png")
	f, err := os.OpenFile(path, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	if err != nil {
		t.Fatal(err)
	}
	defer os.Remove(path)
	err = png.Encode(f, img)
	f.Close()
	if err != nil {
		t.Fatal(err)
	}
	ticker := time.NewTicker(50 * time.Millisecond)
	defer ticker.Stop()
	previous := ""
	for range ticker.C {
		value, err := os.ReadFile(mode)
		if os.IsNotExist(err) {
			return
		}
		if err != nil {
			continue
		}
		action := string(value)
		a := session{ID: "1", Source: "codex", State: "working", Title: "重构支付接口", Project: "Checkout", Elapsed: 360, Age: 1, Total: 8, Completed: 5}
		b := session{ID: "2", Source: "claude", State: "working", Title: "迁移测试数据库", Project: "Storage", Elapsed: 720, Age: 3}
		c := session{ID: "3", Source: "gemini", State: "done", Title: "发布更新说明", Project: "Docs", Elapsed: 2520, Age: 75}
		var failure error
		switch action {
		case "waiting":
			b.State = "waiting"
			b.Detail = "允许执行迁移吗？"
		case "error":
			b.State = "error"
			b.Detail = "有 3 个测试未通过"
		case "question":
			b.State = "question"
			b.Detail = "是否保留备份？"
		case "done":
			b.State = "done"
		case "stale":
			b.Age = 301
		case "offline":
			failure = errors.New("offline")
		case "paused", "private", "empty", "working", "single":
		default:
			continue
		}
		data := glanceState{Product: "Glance Bridge", Paused: action == "paused", Sessions: []inputRow{{session: a}, {session: b}, {session: c}}}
		if action == "empty" {
			data.Sessions = nil
		}
		if action == "single" {
			data.Sessions = data.Sessions[:1]
		}
		if previous != action {
			t.Logf("publish %s %d", action, time.Now().UnixMilli())
			m.setPrivacy(action == "private")
			previous = action
		}
		m.publish(data, failure)
	}
}
