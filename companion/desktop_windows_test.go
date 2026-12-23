package main

import (
	"context"
	"fmt"
	"net"
	"net/netip"
	"os"
	"path/filepath"
	"reflect"
	"runtime"
	"strings"
	"testing"
	"time"
	"unsafe"
)

// A native window is created without WS_VISIBLE. No tray icon, clipboard
// access, real credential file, external listener, or user actions are needed.
func TestNativeWindow(t *testing.T) {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	id, err := newIdentity()
	if err != nil {
		t.Fatal(err)
	}
	a := &desktop{cfg: options{ip: "127.0.0.1", port: 0}, id: id, monitor: &monitor{salt: id.Token}, path: filepath.Join(t.TempDir(), "temp.dat")}
	class := fmt.Sprintf("AgentScreen.OffscreenTest.%d", time.Now().UnixNano())
	if !a.create(class) {
		t.Fatal("could not create hidden Win32 test window")
	}
	defer func() {
		destroyWindow.Call(a.hwnd)
		active = nil
		h, _, _ := kernel.NewProc("GetModuleHandleW").Call(0)
		user.NewProc("UnregisterClassW").Call(uintptr(unsafe.Pointer(wide(class))), h)
	}()
	a.checkNetwork()
	defer a.stopLink()
	if a.phone == nil || len(a.ui.qr) < 53 {
		t.Fatal("missing TLS server or QR matrix")
	}
	r := a.client()
	if r.right <= 0 || r.bottom <= 0 {
		t.Fatal("no client area")
	}
	for i := selectAdapter; i < lastAction; i++ {
		b := areas[i]
		center := uintptr((b.x+b.w/2)*int(r.right)/windowWidth) | uintptr((b.y+b.h/2)*int(r.bottom)/windowHeight)<<16
		if a.hit(center) != i {
			t.Fatal("incorrect DPI hit testing")
		}
	}
	a.keydown(9)
	if a.ui.focus != selectAdapter {
		t.Fatal("Tab focus")
	}
	a.activate(showCode)
	if !a.ui.hidden {
		t.Fatal("hide QR")
	}
	a.monitor.publish(glanceState{Sessions: []inputRow{{session: session{State: "question", Title: "private"}}}}, nil)
	a.activate(togglePrivate)
	if !a.ui.private || a.monitor.snapshot().Sessions[0].Title != "" {
		t.Fatal("privacy toggle")
	}
	loaded, err := loadIdentity(a.path)
	if err != nil || !loaded.Privacy {
		t.Fatal("privacy not persisted")
	}
	a.phone.lastPhone.Store(time.Now().Unix())
	a.tick()
	if !a.ui.phone || a.ui.waiting != 1 || a.ui.bridge != "ok" {
		t.Fatal("unexpected dashboard state")
	}
	a.paint()
	if shown, _, _ := user.NewProc("IsWindowVisible").Call(a.hwnd); shown != 0 {
		t.Fatal("test window must stay hidden")
	}
}

func TestNetworkSelection(t *testing.T) {
	items := []adapter{{name: "Wi-Fi", ip: "192.168.1.2", score: 80}, {name: "Ethernet", ip: "10.1.1.3", score: 70}}
	if a, ok := chooseNetwork(items, ""); !ok || a != items[0] {
		t.Error("default route")
	}
	if a, ok := chooseNetwork(items, items[1].ip); !ok || a != items[1] {
		t.Error("explicit route")
	}
	if _, ok := chooseNetwork(items, "10.3.2.1"); ok {
		t.Error("silently switched networks")
	}
	for _, a := range networks() {
		ip, err := netip.ParseAddr(a.ip)
		if err != nil || (!ip.IsPrivate() && !overlayIP(a.ip) && !a.onLink.Contains(ip)) || !ip.Is4() {
			t.Error("non-private address")
		}
	}
	virtual := []adapter{{name: "Overlay", ip: "100.90.1.2", score: 20}}
	if _, ok := chooseNetwork(virtual, ""); ok {
		t.Fatal("shared IP bound automatically")
	}
	if _, ok := chooseNetwork(virtual, "100.90.1.2"); !ok {
		t.Fatal("explicit shared IP ignored")
	}
	a := desktop{id: identity{Preferred: "30.31.14.102"}}
	if chosen, ok := a.selectedNetwork(items); !ok || chosen != items[0] || a.manualNetwork(chosen.ip) {
		t.Fatal("stale Windows lease blocked automatic Wi-Fi selection")
	}
	if _, ok := a.selectedNetwork(virtual); ok {
		t.Fatal("stale lease selected an overlay automatically")
	}
	a.cfg.ip = a.id.Preferred
	if _, ok := a.selectedNetwork(items); ok {
		t.Fatal("ignored explicit bind")
	}
	a.cfg.ip = ""
	a.id.Preferred = items[1].ip
	if chosen, ok := a.selectedNetwork(items); !ok || chosen != items[1] || !a.manualNetwork(chosen.ip) {
		t.Fatal("lost explicit selection")
	}
}

func TestDirectWireless(t *testing.T) {
	ip := netip.MustParseAddr("203.0.113.102")
	p := localWiFiPrefix(ip, 24, true)
	if p.String() != "203.0.113.0/24" || localWiFiPrefix(ip, 24, false).IsValid() || localWiFiPrefix(ip, 0, true).IsValid() {
		t.Fatal("invalid Wi-Fi selection")
	}
	l := privateListener{peers: p}
	if !l.accepts(net.ParseIP("203.0.113.44")) {
		t.Fatal("local phone blocked")
	}
	for _, peer := range []string{"203.0.112.11", "10.0.0.2", "8.8.8.8", "127.0.0.1", "::1"} {
		if l.accepts(net.ParseIP(peer)) {
			t.Fatal("off-link peer accepted")
		}
	}
}

func TestRoutedCampus(t *testing.T) {
	pc := netip.MustParseAddr("30.31.68.71")
	wlan := adapter{ip: pc.String(), onLink: localWiFiPrefix(pc, 24, true)}
	l := privateListener{peers: wlan.wifiPeers(pc)}
	if l.peers.String() != "30.31.0.0/16" {
		t.Fatal("unexpected WLAN peer scope")
	}
	for _, addr := range []string{"30.31.139.22", "30.31.139.49", "30.31.68.44", "30.31.14.31"} {
		if !l.accepts(net.ParseIP(addr)) {
			t.Fatalf("phone lease %s was blocked", addr)
		}
	}
	for _, addr := range []string{"30.32.139.22", "31.31.139.22", "10.0.0.1", "8.8.8.8", "::1"} {
		if l.accepts(net.ParseIP(addr)) {
			t.Fatalf("accepted %s outside the WLAN scope", addr)
		}
	}
	if wlan.wifiPeers(netip.MustParseAddr("30.31.14.2")).IsValid() || (adapter{}).wifiPeers(pc).IsValid() {
		t.Fatal("a routed prefix requires a matching physical WLAN")
	}
}

func TestUpgradeRemovesOnlyLegacyLeases(t *testing.T) {
	id, err := newIdentity()
	if err != nil {
		t.Fatal(err)
	}
	id.Privacy, id.Bluetooth = true, true
	old := id
	old.LegacyPhoneIP = "30.31.139.49"
	old.Preferred = "30.31.14.102"
	path := filepath.Join(t.TempDir(), "pairing.dat")
	if err = saveIdentity(path, old); err != nil {
		t.Fatal(err)
	}
	saved, err := loadIdentity(path)
	if err != nil || saved.LegacyPhoneIP != old.LegacyPhoneIP {
		t.Fatal("failed to read legacy lease")
	}
	const endpoint = "30.31.68.71:58768"
	if strings.Count(saved.pairing(endpoint), "|") != 3 ||
		!strings.HasSuffix(saved.dualCode(endpoint, "001122AABBCC"), "||001122AABBCC") {
		t.Fatal("new QR included a phone lease")
	}
	if err = saved.upgradeWiFi(path); err != nil {
		t.Fatal(err)
	}
	saved, err = loadIdentity(path)
	if err != nil || !reflect.DeepEqual(saved, id) {
		t.Fatal("pairing changed or old address persisted")
	}
	saved.Preferred = "192.168.1.77"
	if saved.upgradeWiFi(path) != nil || saved.Preferred == "" {
		t.Fatal("discarded a manual adapter preference without legacy binding")
	}
}

func TestInstalledGlance(t *testing.T) {
	if os.Getenv("AGENT_SCREEN_LIVE_TEST") != "1" {
		t.Skip("live read-only test not requested")
	}
	cli := locateGlance("")
	if cli == "" {
		t.Fatal("Glance CLI not found")
	}
	endpoint := discoverURL(context.Background(), cli)
	if endpoint == "" {
		t.Fatal("local Glance is not running")
	}
	raw, err := fetchState(context.Background(), newGlanceClient(), endpoint)
	if err != nil {
		t.Fatal("could not read Glance")
	}
	id, err := newIdentity()
	if err != nil {
		t.Fatal(err)
	}
	cache := &configCache{path: glanceSettingsFile()}
	raw.Settings = cache.read()
	s := sanitize(raw, id.Token, false)
	t.Logf("Glance status %s, %d sessions", s.Status, len(s.Sessions))
	if !raw.Paused && !s.Screen.Hidden && len(raw.Sessions) > 0 && len(s.Sessions) == 0 {
		t.Fatal("session projection failed")
	}
	if !raw.Paused {
		for _, d := range raw.Devices {
			if d.ID == phoneProfileID && s.Screen.Source != "phone" {
				t.Fatal("virtual profile lost priority")
			}
		}
		t.Logf("Output: %s, work %s, idle %s", s.Screen.Source, s.Screen.Work, s.Screen.Idle)
	}
	for _, row := range s.Sessions {
		if len(row.ID) != 24 || row.Source == "" || row.State == "" || len(row.Title) > 96 || len(row.Detail) > 160 {
			t.Error("malformed live projection")
		}
	}
}
