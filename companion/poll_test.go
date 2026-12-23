package main

import (
	"context"
	"encoding/hex"
	"encoding/json"
	"errors"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestPollCursor(t *testing.T) {
	m := &monitor{}
	input := glanceState{Sessions: []inputRow{{session: session{ID: "1", Source: "codex", Title: "测试", Age: 290, Elapsed: 61, State: "working"}}}}
	m.publish(input, nil)
	initial, tag, err := m.poll(context.Background(), "", time.Second)
	if err != nil || initial.Sessions[0].Elapsed != 61 || len(tag) != 34 || tag[0] != '"' || tag[len(tag)-1] != '"' {
		t.Fatal("missing cursor")
	}
	input.Sessions[0].Elapsed = 63
	input.Sessions[0].Age = 299
	m.publish(input, nil)
	started := time.Now()
	same, newTag, err := m.poll(context.Background(), tag, 80*time.Millisecond)
	if err != nil || newTag != tag || same.Sessions[0].Elapsed != 63 || time.Since(started) < 70*time.Millisecond {
		t.Fatal("second-only change woke client or response stale")
	}

	for _, field := range []string{"stale", "minute", "title", "state", "privacy", "pause"} {
		done := make(chan string, 1)
		go func(tag string) { _, next, _ := m.poll(context.Background(), tag, time.Second); done <- next }(tag)
		select {
		case <-done:
			t.Fatalf("%s changed too early", field)
		case <-time.After(18 * time.Millisecond):
		}
		switch field {
		case "stale":
			input.Sessions[0].Age = 300
		case "minute":
			input.Sessions[0].Elapsed = 120
		case "title":
			input.Sessions[0].Title = "新标题"
		case "state":
			input.Sessions[0].State = "waiting"
		case "privacy":
			m.setPrivacy(true)
		case "pause":
			input.Paused = true
		}
		if field != "privacy" {
			m.publish(input, nil)
		}
		select {
		case next := <-done:
			if next == tag {
				t.Fatalf("%s ignored", field)
			}
			tag = next
		case <-time.After(400 * time.Millisecond):
			t.Fatalf("%s did not release poll", field)
		}
	}
}

func TestPollDisconnectAndAuth(t *testing.T) {
	m := &monitor{}
	m.publish(glanceState{}, nil)
	id, err := newIdentity()
	if err != nil {
		t.Fatal(err)
	}
	l := &link{}
	tag := tagOf(m.snapshot())
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	stopped := make(chan struct{})
	go func() {
		defer close(stopped)
		req := httptest.NewRequest("GET", "/v1/snapshot", nil).WithContext(ctx)
		req.Header.Set("If-None-Match", tag)
		req.Header.Set("Authorization", "Bearer "+hex.EncodeToString(id.Token))
		l.handler(id, m).ServeHTTP(httptest.NewRecorder(), req)
	}()
	select {
	case <-stopped:
		t.Fatal("did not wait")
	case <-time.After(20 * time.Millisecond):
	}
	cancel()
	select {
	case <-stopped:
	case <-time.After(300 * time.Millisecond):
		t.Fatal("poll leaked after disconnect")
	}
	if l.connected() {
		t.Fatal("cancelled poll delivered data")
	}
	req := httptest.NewRequest("GET", "/v1/snapshot", nil)
	req.Header.Set("If-None-Match", tag)
	resp := httptest.NewRecorder()
	started := time.Now()
	l.handler(id, m).ServeHTTP(resp, req)
	if resp.Code != 401 || time.Since(started) > 250*time.Millisecond {
		t.Fatal("401 must not wait")
	}
	req.Header.Set("If-None-Match", "other")
	req.Header.Set("Authorization", "Bearer "+hex.EncodeToString(id.Token))
	resp = httptest.NewRecorder()
	l.handler(id, m).ServeHTTP(resp, req)
	if resp.Code != 200 || resp.Header().Get("ETag") != tag || !json.Valid(resp.Body.Bytes()) || !strings.Contains(resp.Body.String(), "ok") {
		t.Fatal("bad poll response")
	}
	if _, _, err := m.poll(ctx, tag, time.Second); !errors.Is(err, context.Canceled) {
		t.Fatal("cancel ignored")
	}
}

func TestResumeWakesOfflinePoll(t *testing.T) {
	m := &monitor{}
	m.publish(glanceState{}, nil)
	_, live, _ := m.poll(context.Background(), "", 0)
	m.readAt = time.Now().Add(-freshFor + 50*time.Millisecond)
	state, offline, err := m.poll(context.Background(), live, time.Second)
	if err != nil || state.Status != "offline" || offline == live {
		t.Fatal("stale state not replaced")
	}
	done := make(chan string, 1)
	go func() { _, next, _ := m.poll(context.Background(), offline, time.Second); done <- next }()
	time.Sleep(20 * time.Millisecond)
	m.publish(glanceState{}, nil)
	select {
	case tag := <-done:
		if tag != live {
			t.Fatal("failed to resume")
		}
	case <-time.After(400 * time.Millisecond):
		t.Fatal("listener not woken")
	}
}
