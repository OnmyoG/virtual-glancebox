package main

import (
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"os"
	"runtime"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
	"unsafe"

	"golang.org/x/sys/windows"
)

var (
	bluetoothAPI = windows.NewLazySystemDLL("bthprops.cpl")
	winSockAPI   = windows.NewLazySystemDLL("ws2_32.dll")
	btAccept     = winSockAPI.NewProc("accept")
	btLocal      = winSockAPI.NewProc("getsockname")
	btSDP        = winSockAPI.NewProc("WSASetServiceW")
)

func localRadio() (string, error) {
	first := bluetoothAPI.NewProc("BluetoothFindFirstRadio")
	info := bluetoothAPI.NewProc("BluetoothGetRadioInfo")
	done := bluetoothAPI.NewProc("BluetoothFindRadioClose")
	if first.Find() != nil || info.Find() != nil || done.Find() != nil {
		return "", errNoRadio
	}
	var radio windows.Handle
	size := uint32(4)
	h, _, _ := first.Call(uintptr(unsafe.Pointer(&size)), uintptr(unsafe.Pointer(&radio)))
	if h == 0 {
		return "", errNoRadio
	}
	defer done.Call(h)
	defer windows.CloseHandle(radio)
	var data struct {
		size                  uint32
		addr                  uint64
		name                  [248]uint16
		class                 uint32
		version, manufacturer uint16
	}
	data.size = uint32(unsafe.Sizeof(data))
	if r, _, _ := info.Call(uintptr(radio), uintptr(unsafe.Pointer(&data))); r != 0 || data.addr == 0 {
		return "", errNoRadio
	}
	return fmt.Sprintf("%012X", data.addr&0xffffffffffff), nil
}

type rfAddress string

func (a rfAddress) Network() string { return "rfcomm" }
func (a rfAddress) String() string  { return string(a) }

type rfSocket struct {
	fd     windows.Handle
	closed atomic.Bool
}

func (s *rfSocket) Close() error {
	if s.closed.Swap(true) {
		return nil
	}
	_ = windows.Shutdown(s.fd, windows.SHUT_RDWR)
	return windows.Closesocket(s.fd)
}
func (s *rfSocket) LocalAddr() net.Addr                { return rfAddress("computer") }
func (s *rfSocket) RemoteAddr() net.Addr               { return rfAddress("phone") }
func (s *rfSocket) SetDeadline(t time.Time) error      { return os.ErrNoDeadline }
func (s *rfSocket) SetReadDeadline(t time.Time) error  { return os.ErrNoDeadline }
func (s *rfSocket) SetWriteDeadline(t time.Time) error { return os.ErrNoDeadline }
func (s *rfSocket) Read(p []byte) (int, error) {
	if s.closed.Load() {
		return 0, net.ErrClosed
	}
	if len(p) == 0 {
		return 0, nil
	}
	var n, flags uint32
	buf := windows.WSABuf{Buf: &p[0], Len: uint32(len(p))}
	err := windows.WSARecv(s.fd, &buf, 1, &n, &flags, nil, nil)
	if err == nil && n == 0 {
		err = io.EOF
	}
	return int(n), err
}
func (s *rfSocket) Write(p []byte) (int, error) {
	offset := 0
	for offset < len(p) {
		if s.closed.Load() {
			return offset, net.ErrClosed
		}
		var n uint32
		buf := windows.WSABuf{Buf: &p[offset], Len: uint32(min(4096, len(p)-offset))}
		err := windows.WSASend(s.fd, &buf, 1, &n, 0, nil, nil)
		offset += int(n)
		if err != nil {
			return offset, err
		}
		if n == 0 {
			return offset, io.ErrShortWrite
		}
	}
	return offset, nil
}

type rfListener struct {
	fd      windows.Handle
	local   syscall.RawSockaddrAny
	address windows.CSAddrInfo
	query   windows.WSAQUERYSET
	once    sync.Once
}

func (l *rfListener) Addr() net.Addr { return rfAddress("Agent Screen") }
func (l *rfListener) Close() error {
	l.once.Do(func() {
		_ = l.advertise(2) // RNRSERVICE_DELETE, only our own service class
		windows.Closesocket(l.fd)
	})
	return nil
}
func (l *rfListener) Accept() (net.Conn, error) {
	fd, _, err := btAccept.Call(uintptr(l.fd), 0, 0)
	if windows.Handle(fd) == windows.InvalidHandle {
		return nil, err
	}
	return &rfSocket{fd: windows.Handle(fd)}, nil
}
func (l *rfListener) advertise(op uintptr) error {
	r, _, e := btSDP.Call(uintptr(unsafe.Pointer(&l.query)), op, 0)
	runtime.KeepAlive(l)
	if int32(r) != 0 {
		return e
	}
	return nil
}

func openRadio(id identity, m *monitor) (*radioService, error) {
	mac, e := localRadio()
	if e != nil {
		return nil, e
	}
	guid, e := windows.GUIDFromString("{" + rfcommUUID + "}")
	if e != nil {
		return nil, e
	}
	fd, e := windows.Socket(windows.AF_BTH, windows.SOCK_STREAM, windows.BTHPROTO_RFCOMM)
	if e != nil {
		return nil, fmt.Errorf("蓝牙套接字不可用 (%w)", e)
	}
	active := false
	defer func() {
		if !active {
			windows.Closesocket(fd)
		}
	}()
	// Enforce system pairing and encryption as well as application-level TLS.
	for _, opt := range []int{0x80000001, 0x00000002} {
		if e = windows.SetsockoptInt(fd, windows.BTHPROTO_RFCOMM, opt, 1); e != nil {
			return nil, fmt.Errorf("无法启用安全蓝牙连接 (%w)", e)
		}
	}
	if e = windows.Bind(fd, &windows.SockaddrBth{Port: ^uint32(0)}); e != nil {
		return nil, fmt.Errorf("蓝牙通道不可用 (%w)", e)
	}
	if e = windows.Listen(fd, 4); e != nil {
		return nil, fmt.Errorf("蓝牙监听失败 (%w)", e)
	}
	l := &rfListener{fd: fd}
	size := int32(unsafe.Sizeof(l.local))
	r, _, err := btLocal.Call(uintptr(fd), uintptr(unsafe.Pointer(&l.local)), uintptr(unsafe.Pointer(&size)))
	if int32(r) != 0 {
		return nil, fmt.Errorf("蓝牙地址不可用 (%w)", err)
	}
	raw := (*windows.RawSockaddrBth)(unsafe.Pointer(&l.local))
	channel := binary.LittleEndian.Uint32(raw.Port[:])
	if size < int32(unsafe.Sizeof(*raw)) || channel == 0 || channel > 30 {
		return nil, errNoRadio
	}
	l.address = windows.CSAddrInfo{
		LocalAddr:  windows.SocketAddress{Sockaddr: &l.local, SockaddrLength: int32(unsafe.Sizeof(*raw))},
		SocketType: windows.SOCK_STREAM, Protocol: windows.BTHPROTO_RFCOMM,
	}
	name, _ := windows.UTF16PtrFromString("Agent Screen")
	l.query = windows.WSAQUERYSET{Size: uint32(unsafe.Sizeof(l.query)), NameSpace: windows.NS_BTH,
		ServiceInstanceName: name, ServiceClassId: &guid, NumberOfCsAddrs: 1, SaBuffer: &l.address}
	if e = l.advertise(0); e != nil {
		return nil, fmt.Errorf("蓝牙服务注册失败 (%w)", e)
	}
	active = true
	return newRadioService(l, mac, id, m)
}
