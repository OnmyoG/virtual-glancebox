package main

import (
	"strings"
	"unsafe"

	"golang.org/x/sys/windows"
)

var (
	kernel      = windows.NewLazySystemDLL("kernel32.dll")
	shell       = windows.NewLazySystemDLL("shell32.dll")
	moveMemory  = kernel.NewProc("RtlMoveMemory")
	shellNotify = shell.NewProc("Shell_NotifyIconW")
	showWindow  = user.NewProc("ShowWindow")
	foreground  = user.NewProc("SetForegroundWindow")
)

const trayMessage = 0x8001

type notifyData struct {
	size                uint32
	window              uintptr
	id, flags, callback uint32
	icon                uintptr
	tip                 [128]uint16
	state, stateMask    uint32
	info                [256]uint16
	version             uint32
	title               [64]uint16
	infoFlags           uint32
	guid                windows.GUID
	balloon             uintptr
}

func (a *desktop) showTray(visible bool) bool {
	data := notifyData{window: a.hwnd, id: 1, flags: 7, callback: trayMessage, icon: a.icon}
	data.size = uint32(unsafe.Sizeof(data))
	tip, _ := windows.UTF16FromString("Agent 小屏 · 点击显示窗口")
	copy(data.tip[:], tip)
	op := uintptr(0)
	if !visible {
		op = 2
	}
	ok, _, _ := shellNotify.Call(op, uintptr(unsafe.Pointer(&data)))
	a.tray = visible && ok != 0
	return ok != 0
}
func (a *desktop) restore() {
	if a.tray {
		a.showTray(false)
	}
	showWindow.Call(a.hwnd, 9)
	foreground.Call(a.hwnd)
	a.refresh()
}
func (a *desktop) popup(labels []string, checked int, anchor bool) int {
	menu, _, _ := user.NewProc("CreatePopupMenu").Call()
	if menu == 0 {
		return -1
	}
	defer user.NewProc("DestroyMenu").Call(menu)
	for i, txt := range labels {
		flags := uintptr(0)
		if i == checked {
			flags |= 8
		}
		name := strings.ReplaceAll(txt, "&", "&&")
		user.NewProc("AppendMenuW").Call(menu, flags, uintptr(i+1), uintptr(unsafe.Pointer(wide(name))))
	}
	var p point
	if anchor {
		r := a.client()
		target := areas[selectAdapter]
		p = point{int32(target.x) * r.right / windowWidth, int32(target.y+target.h) * r.bottom / windowHeight}
		user.NewProc("ClientToScreen").Call(a.hwnd, uintptr(unsafe.Pointer(&p)))
	} else {
		user.NewProc("GetCursorPos").Call(uintptr(unsafe.Pointer(&p)))
	}
	foreground.Call(a.hwnd)
	result, _, _ := user.NewProc("TrackPopupMenu").Call(menu, 0x102, uintptr(p.x), uintptr(p.y), 0, a.hwnd, 0)
	user.NewProc("PostMessageW").Call(a.hwnd, 0, 0, 0)
	return int(result) - 1
}

// Windows owns GlobalAlloc memory after a successful SetClipboardData.
func clipboardFormat(format uintptr, data []uint16) bool {
	size := uintptr(len(data)) * 2
	h, _, _ := kernel.NewProc("GlobalAlloc").Call(0x2, size)
	if h == 0 {
		return false
	}
	p, _, _ := kernel.NewProc("GlobalLock").Call(h)
	if p != 0 {
		moveMemory.Call(p, uintptr(unsafe.Pointer(&data[0])), size)
		kernel.NewProc("GlobalUnlock").Call(h)
		if ok, _, _ := user.NewProc("SetClipboardData").Call(format, h); ok != 0 {
			return true
		}
	}
	kernel.NewProc("GlobalFree").Call(h)
	return false
}

// Do not let Windows clipboard history or cloud clipboard retain pairing keys.
func copySecret(h uintptr, text string) bool {
	secret, err := windows.UTF16FromString(text)
	if err != nil {
		return false
	}
	defer clear(secret)
	format, _, _ := user.NewProc("RegisterClipboardFormatW").Call(uintptr(unsafe.Pointer(wide("ExcludeClipboardContentFromMonitorProcessing"))))
	if format == 0 {
		return false
	}
	if ok, _, _ := user.NewProc("OpenClipboard").Call(h); ok == 0 {
		return false
	}
	defer user.NewProc("CloseClipboard").Call()
	if ok, _, _ := user.NewProc("EmptyClipboard").Call(); ok == 0 {
		return false
	}
	return clipboardFormat(format, []uint16{0, 0}) && clipboardFormat(13, secret)
}
