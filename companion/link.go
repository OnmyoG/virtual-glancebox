package main

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"math/big"
	"net"
	"net/http"
	"net/netip"
	"strconv"
	"sync/atomic"
	"time"
)

// Certificate pins are stable even when DHCP assigns the PC a different IP.
// The phone verifies SHA-256 of the exact certificate before sending its token.
type identity struct {
	KeyDER        []byte
	Certificate   []byte
	Token         []byte
	IDSalt        []byte // Opaque session IDs remain unlinkable even with the phone credential.
	Privacy       bool
	Preferred     string
	LegacyPhoneIP string `json:"PhoneIP,omitempty"` // Read only for upgrading old pairings.
	Bluetooth     bool
}

func newIdentity() (identity, error) {
	var id identity
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return id, err
	}
	id.KeyDER, err = x509.MarshalECPrivateKey(key)
	if err != nil {
		return id, err
	}
	serial, err := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 128))
	if err != nil {
		return id, err
	}
	now := time.Now()
	template := &x509.Certificate{
		SerialNumber: serial, Subject: pkix.Name{CommonName: "Agent Screen"},
		NotBefore: now.Add(-24 * time.Hour), NotAfter: now.AddDate(10, 0, 0),
		KeyUsage:              x509.KeyUsageDigitalSignature,
		ExtKeyUsage:           []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		BasicConstraintsValid: true,
	}
	id.Certificate, err = x509.CreateCertificate(rand.Reader, template, template, &key.PublicKey, key)
	if err != nil {
		return id, err
	}
	id.Token = make([]byte, 32)
	if _, err = rand.Read(id.Token); err != nil {
		return id, err
	}
	id.IDSalt = make([]byte, 32)
	_, err = rand.Read(id.IDSalt)
	return id, err
}
func (id identity) certificate() (tls.Certificate, error) {
	var empty tls.Certificate
	if len(id.Token) != 32 || len(id.IDSalt) != 32 {
		return empty, errors.New("invalid token")
	}
	key, err := x509.ParseECPrivateKey(id.KeyDER)
	if err != nil {
		return empty, err
	}
	cert, err := x509.ParseCertificate(id.Certificate)
	if err != nil {
		return empty, err
	}
	if !key.PublicKey.Equal(cert.PublicKey) || cert.NotAfter.Before(time.Now()) {
		return empty, errors.New("invalid certificate")
	}
	return tls.Certificate{PrivateKey: key, Certificate: [][]byte{id.Certificate}, Leaf: cert}, nil
}
func (id identity) pairing(address string) string {
	pin := sha256.Sum256(id.Certificate)
	return fmt.Sprintf("ag1|%s|%x|%x", address, pin, id.Token)
}

// The local admin UI is a native window. The TLS listener exposes exactly one
// authenticated read-only endpoint. No pairing, discovery, or control over HTTP.
type link struct {
	address   string
	server    *http.Server
	listener  net.Listener
	lastPhone atomic.Int64
	failed    atomic.Bool
}

type privateListener struct {
	net.Listener
	overlay bool
	peers   netip.Prefix
}

func (l privateListener) accepts(ip net.IP) bool {
	if l.peers.IsValid() {
		addr, ok := netip.AddrFromSlice(ip.To4())
		return ok && l.peers.Contains(addr)
	}
	return ip.IsPrivate() || ip.IsLoopback() || l.overlay && overlayIP(ip.String())
}

// Check the address scope before TLS. All reads also require the QR credential.
func (l privateListener) Accept() (net.Conn, error) {
	for {
		conn, err := l.Listener.Accept()
		if err != nil {
			return nil, err
		}
		peer, ok := conn.RemoteAddr().(*net.TCPAddr)
		if ok && l.accepts(peer.IP) {
			return conn, nil
		}
		conn.Close()
	}
}

func (l *link) connected() bool {
	t := l.lastPhone.Load()
	elapsed := time.Now().Unix() - t
	return t > 0 && elapsed >= 0 && elapsed < 20 && !l.failed.Load()
}
func (l *link) close() {
	if l == nil {
		return
	}
	l.server.Close()
	l.listener.Close()
}
func (l *link) handler(id identity, m *monitor) http.Handler {
	expected := []byte("Bearer " + hex.EncodeToString(id.Token))
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		if r.Method != http.MethodGet || r.RequestURI != "/v1/snapshot" || r.ContentLength != 0 {
			w.WriteHeader(http.StatusNotFound)
			return
		}
		auth := r.Header.Values("Authorization")
		if len(auth) != 1 || subtle.ConstantTimeCompare([]byte(auth[0]), expected) != 1 {
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		state, tag, err := m.poll(r.Context(), r.Header.Get("If-None-Match"), 10*time.Second)
		if err != nil {
			return
		}
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		w.Header().Set("ETag", tag)
		if json.NewEncoder(w).Encode(state) == nil {
			l.lastPhone.Store(time.Now().Unix())
		}
	})
}

func openLink(ip string, port int, id identity, m *monitor) (*link, error) {
	return openAdapterLink(adapter{ip: ip}, port, id, m)
}

func openAdapterLink(item adapter, port int, id identity, m *monitor) (*link, error) {
	ip := item.ip
	addr, err := netip.ParseAddr(ip)
	peers := item.wifiPeers(addr)
	if err != nil || !addr.Is4() || (!addr.IsLoopback() && !addr.IsPrivate() && !overlayIP(ip) && !peers.IsValid()) {
		return nil, errors.New("only LAN or loopback addresses are allowed")
	}
	cert, err := id.certificate()
	if err != nil {
		return nil, err
	}
	listener, err := net.Listen("tcp4", net.JoinHostPort(ip, strconv.Itoa(port)))
	if err != nil {
		return nil, err
	}
	config := &tls.Config{MinVersion: tls.VersionTLS12, Certificates: []tls.Certificate{cert}}
	l := &link{address: listener.Addr().String(), listener: tls.NewListener(privateListener{listener, overlayIP(ip), peers}, config)}
	l.server = &http.Server{
		Handler:                      l.handler(id, m),
		DisableGeneralOptionsHandler: true,
		ReadHeaderTimeout:            5 * time.Second, ReadTimeout: 18 * time.Second, WriteTimeout: 18 * time.Second,
		IdleTimeout: 90 * time.Second, MaxHeaderBytes: 8192,
		ErrorLog: log.New(io.Discard, "", 0),
	}
	go func() {
		if err := l.server.Serve(l.listener); err != nil && !errors.Is(err, http.ErrServerClosed) {
			l.failed.Store(true)
		}
	}()
	return l, nil
}
