package main

import (
	"github.com/skip2/go-qrcode"
	"image"
	"image/color"
	"image/png"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestPanelRendering(t *testing.T) {
	// Deliberately bogus credentials, never from the user's machine.
	qr, err := qrcode.New("ag1|192.168.10.25:58768|"+strings.Repeat("10", 32)+"|"+strings.Repeat("aa", 32), qrcode.Medium)
	if err != nil {
		t.Fatal(err)
	}
	fixture := panel{bridge: "ok", network: "WLAN", ip: "192.168.10.25:58768", qr: qr.Bitmap()}
	for _, view := range []string{"pair", "phone", "unplugged", "offline", "bluetooth"} {
		p := fixture
		switch view {
		case "bluetooth":
			p.source = "phone"
			p.scene = "萤火虫   /   鱼缸"
			p.radio = true
			p.radioWanted = true
			p.qr = nil
			p.phone = true
			p.viaRadio = true
			p.hidden = true
		case "phone":
			p.hidden = true
			p.phone = true
			p.private = true
			p.waiting = 1
			p.working = 3
			p.done = 2
			p.network = "以太网适配器"
		case "unplugged":
			p.bridge = "offline"
			p.qr = nil
			p.ip = ""
			p.network = ""
		case "offline":
			p.bridge = "offline"
		}
		c, err := newCanvas(windowWidth, windowHeight)
		if err != nil {
			t.Fatal(err)
		}
		p.draw(c)
		if c.pixels[0] != bg {
			t.Error("background not filled")
		}
		if dir := os.Getenv("AGENT_SCREEN_RENDER_DIR"); dir != "" {
			savePNG(t, c, filepath.Join(dir, "windows-"+view+".png"))
		}
		c.close()
	}
}

func savePNG(t *testing.T, c *canvas, path string) {
	t.Helper()
	img := image.NewNRGBA(image.Rect(0, 0, c.width, c.height))
	for i, col := range c.pixels {
		img.SetNRGBA(i%c.width, i/c.width, color.NRGBA{R: uint8(col >> 16), G: uint8(col >> 8), B: uint8(col), A: 255})
	}
	file, err := os.Create(path)
	if err != nil {
		t.Fatal(err)
	}
	defer file.Close()
	if err = png.Encode(file, img); err != nil {
		t.Fatal(err)
	}
}
