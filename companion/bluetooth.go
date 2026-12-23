package main

import (
	"context"
	"crypto/sha256"
	"crypto/subtle"
	"crypto/tls"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"regexp"
	"sync"
	"sync/atomic"
	"time"
)

// Private service class for this app. Classic Bluetooth RFCOMM is independent
// of the ESP32's BLE service and never scans for nearby hardware.
const rfcommUUID = "7aa62c7d-678d-4bcb-acf2-ddf34c83374e"

var radioPattern = regexp.MustCompile("^[0-9A-F]{12}$")

func (id identity) dualCode(address, radio string) string {
	if !radioPattern.MatchString(radio) {
		if address == "" {
			return ""
		}
		return id.pairing(address)
	}
	// Wi-Fi is optional. Keep an empty address when the PC only has Bluetooth.
	pinned := sha256.Sum256(id.Certificate)
	// Keep the old phone-address slot empty for compatibility with ag2.
	return fmt.Sprintf("ag2|%s|%x|%x||%s", address, pinned, id.Token, radio)
}

type radioService struct {
	listener net.Listener
	mac      string
	cancel   context.CancelFunc
	ctx      context.Context
	last     atomic.Int64
	failed   atomic.Bool
	wg       sync.WaitGroup
	once     sync.Once
}

func newRadioService(listener net.Listener, mac string, id identity, m *monitor) (*radioService, error) {
	cert, err := id.certificate()
	if err != nil {
		listener.Close()
		return nil, err
	}
	ctx, cancel := context.WithCancel(context.Background())
	b := &radioService{listener: listener, mac: mac, ctx: ctx, cancel: cancel}
	cfg := &tls.Config{MinVersion: tls.VersionTLS12, Certificates: []tls.Certificate{cert}}
	b.wg.Add(1)
	go func() {
		defer b.wg.Done()
		slots := make(chan struct{}, 4)
		for {
			conn, e := listener.Accept()
			if e != nil {
				b.failed.Store(true)
				return
			}
			select {
			case slots <- struct{}{}:
				b.wg.Add(1)
				go func() {
					defer b.wg.Done()
					defer func() { <-slots }()
					b.exchange(conn, cfg, id.Token, m)
				}()
			default:
				conn.Close()
			}
		}
	}()
	return b, nil
}

func (b *radioService) connected() bool {
	if b == nil || b.failed.Load() {
		return false
	}
	elapsed := time.Now().Unix() - b.last.Load()
	return elapsed >= 0 && elapsed < 20
}
func (b *radioService) close() {
	if b == nil {
		return
	}
	b.once.Do(func() {
		b.cancel()
		b.listener.Close()
		b.wg.Wait()
	})
}

// The phone opens a pinned TLS session over the secure Bluetooth socket.
// No shared secret is sent until the PC certificate has been authenticated.
// Frames are a length-prefixed version of exactly the Wi-Fi projection.
func (b *radioService) exchange(raw net.Conn, cfg *tls.Config, token []byte, m *monitor) {
	defer raw.Close()
	stop := context.AfterFunc(b.ctx, func() { raw.Close() })
	defer stop()
	c := tls.Server(raw, cfg)
	// A close timer works even on Bluetooth stacks without SO_RCVTIMEO.
	timer := time.AfterFunc(12*time.Second, func() { raw.Close() })
	defer timer.Stop()
	if err := c.HandshakeContext(b.ctx); err != nil {
		return
	}
	var auth [32]byte
	if _, e := io.ReadFull(c, auth[:]); e != nil {
		return
	}
	valid := subtle.ConstantTimeCompare(auth[:], token) == 1
	clear(auth[:])
	if !valid {
		_, _ = c.Write([]byte{0, 0, 0, 0})
		return
	}
	tag := ""
	for {
		timer.Reset(35 * time.Second)
		var cmd [1]byte
		if _, e := io.ReadFull(c, cmd[:]); e != nil || cmd[0] != 1 {
			return
		}
		data, next, e := m.poll(b.ctx, tag, 10*time.Second)
		if e != nil {
			return
		}
		body, e := json.Marshal(data)
		if e != nil || len(body) > 192*1024 {
			return
		}
		payload := make([]byte, 4+len(body))
		binary.BigEndian.PutUint32(payload, uint32(len(body)))
		copy(payload[4:], body)
		if n, e := c.Write(payload); e != nil || n != len(payload) {
			return
		}
		b.last.Store(time.Now().Unix())
		tag = next
	}
}

var errNoRadio = errors.New("没有可用的蓝牙。请打开电脑蓝牙，再点一次启用。")
