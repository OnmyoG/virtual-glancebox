package main

import (
	"net"
	"os"
	"strings"
	"testing"
	"time"
)

func TestRadioDiscoveryService(t *testing.T) {
	if os.Getenv("AGENT_SCREEN_RADIO_TEST") != "1" {
		t.Skip("opt-in local Bluetooth registration test")
	}
	id, err := newIdentity()
	if err != nil {
		t.Fatal(err)
	}
	m := &monitor{salt: id.IDSalt}
	for n := 0; n < 2; n++ {
		b, e := openRadio(id, m)
		if e != nil {
			t.Fatal(e)
		}
		code := id.dualCode("", b.mac)
		if len(b.mac) != 12 || !strings.HasPrefix(code, "ag2||") || len(strings.Split(code, "|")) != 6 {
			b.close()
			t.Fatal("missing Bluetooth QR fields")
		}
		stopped := make(chan bool)
		go func() { b.close(); close(stopped) }()
		select {
		case <-stopped:
		case <-time.After(3 * time.Second):
			t.Fatal("RFCOMM accept did not stop")
		}
	}
}

func TestRadioTLSClosesPendingConnections(t *testing.T) {
	id, err := newIdentity()
	if err != nil {
		t.Fatal(err)
	}
	l, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	b, err := newRadioService(l, "001122AABBCC", id, &monitor{salt: id.IDSalt})
	if err != nil {
		t.Fatal(err)
	}
	c, e := net.Dial("tcp4", l.Addr().String())
	if e != nil {
		b.close()
		t.Fatal(e)
	}
	defer c.Close()
	b.close()
	if b.connected() {
		t.Fatal("non-authenticated peer connected")
	}
	if id.dualCode("", "") != "" || !strings.HasPrefix(id.dualCode("192.168.60.11:58768", ""), "ag1|") {
		t.Fatal("legacy format changed")
	}
}
