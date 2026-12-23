package main

import (
	"context"
	"crypto/sha256"
	"crypto/tls"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
	"time"
	"unicode/utf8"
)

func TestReadOnlyProjection(t *testing.T) {
	const raw = `{"product":"Glance Bridge","paused":false,"connected":false,"exe":"VERY_PRIVATE","relay":{"token":"VERY_PRIVATE"},"sessions":[{"id":"VERY_PRIVATE","source":"codex","title":"标题一","project":"C:\\VERY_PRIVATE\\project","state":"working","detail":"VERY_PRIVATE","action":"VERY_PRIVATE","age":3,"elapsed":90,"agents":2,"completed":3,"total":5},{"id":"B","state":"question","source":"claude","title":"标题二","action":"请确认版本","tool":"VERY_PRIVATE"}]}`
	local := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != "GET" || r.RequestURI != "/api/state" {
			t.Error("wrong method or URI")
		}
		io.WriteString(w, raw)
	}))
	defer local.Close()
	s, err := fetchState(context.Background(), newGlanceClient(), local.URL)
	if err != nil {
		t.Fatal(err)
	}
	first := sanitize(s, []byte("test"), false)
	if first.Status != "ok" || len(first.Sessions) != 2 {
		t.Fatal("unpaired hardware must work")
	}
	b, _ := json.Marshal(first)
	if strings.Contains(string(b), "VERY_PRIVATE") || strings.Contains(string(b), "relay") {
		t.Fatal("leaked unrelated or private fields")
	}
	a, z := first.Sessions[0], first.Sessions[1]
	if a.Title != "标题一" || a.Project != "project" || a.Detail != "" || a.Elapsed != 90 || a.Completed != 3 || a.Total != 5 || a.Age != 3 || a.Agents != 2 || z.Detail != "请确认版本" {
		t.Fatalf("bad projection %+v", first)
	}
	if a.ID == z.ID || a.ID != sanitize(s, []byte("test"), false).Sessions[0].ID || a.ID == sanitize(s, []byte("changed"), false).Sessions[0].ID {
		t.Fatal("id stability or privacy")
	}
	for _, item := range sanitize(s, []byte("test"), true).Sessions {
		if item.Title != "" || item.Project != "" || item.Detail != "" {
			t.Error("privacy")
		}
	}
	s.Paused = true
	if snap := sanitize(s, nil, false); snap.Status != "paused" || len(snap.Sessions) > 0 {
		t.Fatal("pause must be empty")
	}
}

func TestTextRedaction(t *testing.T) {
	for _, s := range []string{
		"password=HIDDEN_123", "token: HIDDEN_123", "Bearer HIDDEN_123", "密码：HIDDEN_123", "sk-HIDDEN_123",
		"api_key = HIDDEN_123", "https://example.org?token=HIDDEN_123", "HIDDEN_123@example.com",
		"git commit -m HIDDEN_123", "C:\\HIDDEN_123\\file", "/home/HIDDEN_123/test", "const key = 'HIDDEN_123'",
		"可以继续\nHIDDEN_123", "-----BEGIN PRIVATE KEY----- HIDDEN_123",
	} {
		if text := displayText(s, 96); strings.Contains(text, "HIDDEN_123") {
			t.Errorf("unredacted %q", s)
		}
	}
	for _, s := range []string{"🚀调试项目", "中文标题", "Waiting for feedback", "Migrate version 1.0"} {
		if displayText(s, 96) != s {
			t.Errorf("over-redaction %s", s)
		}
	}
	for i := 5; i < 96; i++ {
		s := displayText(strings.Repeat("调试🚀", 50), i)
		if !utf8.ValidString(s) || len(s) > i {
			t.Error("invalid truncation")
		}
	}
}

func TestNoRemoteBridge(t *testing.T) {
	for _, s := range []string{"http://127.0.0.1.evil.example:90/", "http://evil.example:8080", "http://127.0.0.1@1.1.1.1:12", "file://127.0.0.1:123/foo", "http://192.168.1.2:33", "http://127.0.0.1:65536", "https://127.0.0.1:90", "http://localhost:80", "http://[::]:90"} {
		if bridgeURL(s) != "" {
			t.Errorf("accepted non-local URL %s", s)
		}
	}
	if bridgeURL("http://127.0.0.1:321/?secret=notforwarded") != "http://127.0.0.1:321/api/state" {
		t.Error("console path must be fixed")
	}
	target := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { t.Error("followed redirect") }))
	defer target.Close()
	redirect := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { http.Redirect(w, r, target.URL, 302) }))
	defer redirect.Close()
	if _, err := fetchState(context.Background(), newGlanceClient(), redirect.URL); err == nil {
		t.Error("accepted redirect")
	}
}

func TestStateLivenessAndPrivacy(t *testing.T) {
	m := &monitor{}
	if m.snapshot().Status != "offline" {
		t.Fatal("wrong startup")
	}
	row := inputRow{session: session{ID: "x", State: "error", Title: "secret", Project: "hidden", Detail: "private"}}
	m.publish(glanceState{Sessions: []inputRow{row}}, nil)
	before := m.snapshot()
	m.setPrivacy(true)
	s := m.snapshot()
	if s.Sessions[0].Title != "" || before.Sessions[0].Title != "secret" {
		t.Fatal("in-flight privacy transition")
	}
	m.publish(glanceState{Sessions: []inputRow{row}}, nil)
	if m.snapshot().Sessions[0].Title != "" {
		t.Fatal("privacy ignored")
	}
	m.readAt = time.Now().Add(-8 * time.Second)
	if m.snapshot().Status != "offline" {
		t.Fatal("old data")
	}
	m.publish(glanceState{}, errors.New("read failed"))
	b, _ := json.Marshal(m.snapshot())
	if string(b) != `{"v":1,"status":"offline","sessions":[]}` {
		t.Fatal("invalid offline")
	}
}

func TestDPAPIStorage(t *testing.T) {
	id, err := newIdentity()
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(t.TempDir(), "pc", "pairing.dat")
	for _, privacy := range []bool{false, true} {
		id.Privacy = privacy
		if err := saveIdentity(path, id); err != nil {
			t.Fatal(err)
		}
		loaded, err := loadIdentity(path)
		if err != nil || !reflect.DeepEqual(id, loaded) {
			t.Fatal("record mismatch", err)
		}
		b, _ := os.ReadFile(path)
		if strings.Contains(string(b), string(id.Token)) || strings.Contains(string(b), string(id.KeyDER)) {
			t.Fatal("plaintext secrets")
		}
		b[len(b)/2] ^= 1
		if err := os.WriteFile(path, b, 0600); err != nil {
			t.Fatal(err)
		}
		if _, err := loadIdentity(path); err == nil {
			t.Error("accepted corrupted record")
		}
	}
}

func TestLoopbackTLS(t *testing.T) {
	id, err := newIdentity()
	if err != nil {
		t.Fatal(err)
	}
	m := &monitor{salt: id.Token}
	m.publish(glanceState{}, nil)
	for _, ip := range []string{"0.0.0.0", "2001:db8::1", "::", "8.8.8.8", "localhost"} {
		if l, err := openLink(ip, 0, id, m); err == nil {
			l.close()
			t.Fatal("wildcard/public ip allowed")
		}
	}
	l, err := openLink("127.0.0.1", 0, id, m)
	if err != nil {
		t.Fatal(err)
	}
	defer l.close()
	pair := strings.Split(id.pairing(l.address), "|")
	if len(pair) != 4 || pair[0] != "ag1" || pair[1] != l.address || len(pair[2]) != 64 || len(pair[3]) != 64 {
		t.Fatal("pair format")
	}
	// Pin the leaf independently of the OS trust store, just like the phone.
	client := &http.Client{Timeout: 3 * time.Second, Transport: &http.Transport{TLSClientConfig: &tls.Config{
		InsecureSkipVerify: true, VerifyConnection: func(cs tls.ConnectionState) error {
			pin := sha256.Sum256(cs.PeerCertificates[0].Raw)
			if hex.EncodeToString(pin[:]) != pair[2] {
				return errors.New("wrong pin")
			}
			return nil
		},
	}}}
	defer client.CloseIdleConnections()
	base := "https://" + l.address
	for _, tc := range []struct {
		method, uri, auth string
		status            int
	}{
		{"GET", "/v1/snapshot", "", 401},
		{"GET", "/v1/snapshot", "Bearer invalid", 401},
		{"GET", "/v1/snapshot?token=" + pair[3], "", 404},
		{"GET", "/api/state", "Bearer " + pair[3], 404},
		{"POST", "/v1/snapshot", "Bearer " + pair[3], 404},
		{"GET", "/v1/snapshot", "Bearer " + pair[3], 200},
	} {
		req, _ := http.NewRequest(tc.method, base+tc.uri, nil)
		if tc.auth != "" {
			req.Header.Set("Authorization", tc.auth)
		}
		resp, err := client.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		body, _ := io.ReadAll(resp.Body)
		resp.Body.Close()
		if resp.StatusCode != tc.status || resp.Header.Get("Cache-Control") != "no-store" {
			t.Errorf("%s got %d", tc.method, resp.StatusCode)
		}
		if tc.status == 200 {
			if !l.connected() || strings.TrimSpace(string(body)) != `{"v":1,"status":"ok","sessions":[],"screen":{"source":"default","work":"fireflies","idle":"tank","done":0,"minutes":0}}` {
				t.Fatal("bad response")
			}
		} else if l.connected() {
			t.Fatal("unauthenticated request marked phone connected")
		}
	}
	l.close()
	if _, err := client.Get(base + "/v1/snapshot"); err == nil {
		t.Error("link survived close")
	}
}
