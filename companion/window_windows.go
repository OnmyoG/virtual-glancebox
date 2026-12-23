package main

import (
	"context"
	"math"
	"runtime"
	"time"
	"unsafe"

	"golang.org/x/sys/windows"
)

const (
	windowClassName = "AgentScreen.PrivateLAN.v2"
	restoreMessage  = 0x8002
	windowStyle     = 0x00ca0000 // caption, system menu, minimize
)

type point struct{ x, y int32 }
type winClass struct {
	size, style                        uint32
	proc                               uintptr
	classExtra, windowExtra            int32
	instance, icon, cursor, background uintptr
	menu, name                         *uint16
	smallIcon                          uintptr
}
type winMessage struct {
	window         uintptr
	kind           uint32
	wparam, lparam uintptr
	time           uint32
	pos            point
	private        uint32
}
type paintStruct struct {
	dc                 uintptr
	erase              int32
	area               rect
	restore, incUpdate int32
	reserved           [32]byte
}
type trackMouse struct {
	size, flags uint32
	window      uintptr
	hover       uint32
}

var (
	active           *desktop
	defaultWindow    = user.NewProc("DefWindowProcW")
	getClientRect    = user.NewProc("GetClientRect")
	beginPaint       = user.NewProc("BeginPaint")
	endPaint         = user.NewProc("EndPaint")
	invalidate       = user.NewProc("InvalidateRect")
	destroyWindow    = user.NewProc("DestroyWindow")
	getMessage       = user.NewProc("GetMessageW")
	translateMessage = user.NewProc("TranslateMessage")
	dispatchMessage  = user.NewProc("DispatchMessageW")
)

func (a *desktop) client() rect {
	var r rect
	getClientRect.Call(a.hwnd, uintptr(unsafe.Pointer(&r)))
	return r
}
func (a *desktop) refresh() {
	if a.hwnd != 0 {
		invalidate.Call(a.hwnd, 0, 0)
	}
}
func (a *desktop) paint() {
	var ps paintStruct
	dc, _, _ := beginPaint.Call(a.hwnd, uintptr(unsafe.Pointer(&ps)))
	defer endPaint.Call(a.hwnd, uintptr(unsafe.Pointer(&ps)))
	r := a.client()
	c, err := newCanvas(int(r.right), int(r.bottom))
	if err != nil {
		return
	}
	defer c.close()
	a.ui.draw(c)
	c.blit(dc)
}
func (a *desktop) hit(lparam uintptr) action {
	r := a.client()
	if r.right < 1 || r.bottom < 1 {
		return none
	}
	return a.ui.hit(int(int16(lparam))*windowWidth/int(r.right), int(int16(lparam>>16))*windowHeight/int(r.bottom))
}
func (a *desktop) keydown(key uintptr) {
	switch key {
	case 9, 37, 38, 39, 40:
		shift, _, _ := user.NewProc("GetKeyState").Call(0x10)
		backwards := key == 37 || key == 38 || (key == 9 && shift&0x8000 != 0)
		next := a.ui.focus
		for n := none; n < lastAction; n++ {
			if backwards {
				next--
				if next < 1 {
					next = lastAction - 1
				}
			} else {
				next++
				if next >= lastAction {
					next = 1
				}
			}
			if a.ui.enabled(next) {
				a.ui.focus = next
				break
			}
		}
		a.refresh()
	case 13, 32:
		a.activate(a.ui.focus)
	case 27:
		a.ui.focus = none
		a.refresh()
	}
}
func windowProc(hwnd uintptr, msg uint32, w, l uintptr) uintptr {
	a := active
	if a != nil && hwnd == a.hwnd {
		if a.taskbarCreated > 0 && uintptr(msg) == a.taskbarCreated && a.tray {
			if !a.showTray(true) {
				a.restore()
			}
			return 0
		}
		switch msg {
		case 0x0f:
			a.paint()
			return 0 // WM_PAINT
		case 0x14:
			return 1 // WM_ERASEBKGND
		case 0x113:
			a.tick()
			return 0
		case 0x100:
			a.keydown(w)
			return 0
		case 0x200: // WM_MOUSEMOVE
			hit := a.hit(l)
			if a.ui.hover != hit {
				a.ui.hover = hit
				a.refresh()
				tracking := trackMouse{flags: 2, window: hwnd}
				tracking.size = uint32(unsafe.Sizeof(tracking))
				user.NewProc("TrackMouseEvent").Call(uintptr(unsafe.Pointer(&tracking)))
			}
			return 0
		case 0x2a3:
			a.ui.hover = none
			a.pressed = none
			a.refresh()
			return 0
		case 0x20:
			if uint16(l) == 1 && a.ui.hover != none {
				cur, _, _ := user.NewProc("LoadCursorW").Call(0, 32649)
				user.NewProc("SetCursor").Call(cur)
				return 1
			}
		case 0x201:
			a.pressed = a.hit(l)
			a.ui.focus = none
			a.refresh()
			return 0
		case 0x202:
			hit := a.hit(l)
			pressed := a.pressed
			a.pressed = none
			if hit == pressed {
				a.activate(hit)
			}
			return 0
		case 0x112: // WM_SYSCOMMAND
			if w&0xfff0 == 0xf020 && a.showTray(true) {
				showWindow.Call(hwnd, 0)
				return 0
			}
		case restoreMessage:
			a.restore()
			return 0
		case trayMessage:
			switch l {
			case 0x202, 0x203:
				a.restore()
			case 0x205:
				switch a.popup([]string{"显示 Agent 小屏", "退出并停止同步"}, -1, false) {
				case 0:
					a.restore()
				case 1:
					destroyWindow.Call(hwnd)
				}
			}
			return 0
		case 0x02e0: // WM_DPICHANGED
			var target rect
			moveMemory.Call(uintptr(unsafe.Pointer(&target)), l, unsafe.Sizeof(target))
			user.NewProc("SetWindowPos").Call(hwnd, 0, uintptr(target.left), uintptr(target.top), uintptr(target.right-target.left), uintptr(target.bottom-target.top), 0x14)
			a.refresh()
			return 0
		case 2: // WM_DESTROY
			user.NewProc("KillTimer").Call(hwnd, 1)
			if a.tray {
				a.showTray(false)
			}
			user.NewProc("PostQuitMessage").Call(0)
			return 0
		}
	}
	result, _, _ := defaultWindow.Call(hwnd, uintptr(msg), w, l)
	return result
}

func appBounds() rect {
	var work rect
	user.NewProc("SystemParametersInfoW").Call(48, 0, uintptr(unsafe.Pointer(&work)), 0)
	if work.right == 0 {
		work = rect{0, 0, 1024, 768}
	}
	dpi := uintptr(96)
	if proc := user.NewProc("GetDpiForSystem"); proc.Find() == nil {
		dpi, _, _ = proc.Call()
	}
	scale := min(float64(dpi)/96, float64(work.right-work.left-32)/windowWidth, float64(work.bottom-work.top-80)/windowHeight)
	width, height := int32(math.Round(windowWidth*scale)), int32(math.Round(windowHeight*scale))
	bounds := rect{0, 0, width, height}
	if proc := user.NewProc("AdjustWindowRectExForDpi"); proc.Find() == nil {
		proc.Call(uintptr(unsafe.Pointer(&bounds)), windowStyle, 0, 0, dpi)
	} else {
		user.NewProc("AdjustWindowRectEx").Call(uintptr(unsafe.Pointer(&bounds)), windowStyle, 0, 0)
	}
	width, height = bounds.right-bounds.left, bounds.bottom-bounds.top
	x, y := (work.right+work.left-width)/2, (work.bottom+work.top-height)/2
	return rect{x, y, x + width, y + height}
}

func (a *desktop) create(className string) bool {
	active = a
	module, _, _ := kernel.NewProc("GetModuleHandleW").Call(0)
	icon, _, _ := user.NewProc("LoadImageW").Call(module, 1, 1, 32, 32, 0x8000)
	small, _, _ := user.NewProc("LoadImageW").Call(module, 1, 1, 16, 16, 0x8000)
	if icon == 0 {
		icon, _, _ = user.NewProc("LoadIconW").Call(0, 32512)
	}
	if small == 0 {
		small = icon
	}
	a.icon = small
	cursor, _, _ := user.NewProc("LoadCursorW").Call(0, 32512)
	cls := winClass{style: 3, proc: windows.NewCallback(windowProc), instance: module, icon: icon, cursor: cursor, name: wide(className), smallIcon: small}
	cls.size = uint32(unsafe.Sizeof(cls))
	if registered, _, _ := user.NewProc("RegisterClassExW").Call(uintptr(unsafe.Pointer(&cls))); registered == 0 {
		return false
	}
	r := appBounds()
	a.hwnd, _, _ = user.NewProc("CreateWindowExW").Call(0, uintptr(unsafe.Pointer(cls.name)), uintptr(unsafe.Pointer(wide("Agent 小屏"))), windowStyle, uintptr(r.left), uintptr(r.top), uintptr(r.right-r.left), uintptr(r.bottom-r.top), 0, 0, module, 0)
	if a.hwnd == 0 {
		return false
	}
	a.taskbarCreated, _, _ = user.NewProc("RegisterWindowMessageW").Call(uintptr(unsafe.Pointer(wide("TaskbarCreated"))))
	dark := int32(1)
	dwm := windows.NewLazySystemDLL("dwmapi.dll").NewProc("DwmSetWindowAttribute")
	if dwm.Find() == nil {
		dwm.Call(a.hwnd, 20, uintptr(unsafe.Pointer(&dark)), 4)
	}
	return true
}

func runWindow(cfg options) {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	if h, _, _ := user.NewProc("FindWindowW").Call(uintptr(unsafe.Pointer(wide(windowClassName))), 0); h != 0 {
		user.NewProc("PostMessageW").Call(h, restoreMessage, 0, 0)
		return
	}
	// An old tray instance would otherwise own the Wi-Fi port and answer
	// with a v1 snapshot. Ask before closing it, preserving the saved identity.
	legacy := wide("AgentScreen.PrivateLAN.v1")
	oldWindow := func() uintptr {
		h, _, _ := user.NewProc("FindWindowW").Call(uintptr(unsafe.Pointer(legacy)), uintptr(unsafe.Pointer(wide("Agent 小屏"))))
		return h
	}
	if h := oldWindow(); h != 0 {
		if message(0, "旧版 Agent 小屏正在运行。退出旧版并启动 Virtual GlanceBox？\n\n已保存的配对会保留，不会关闭 Glance。", 0x24) != 6 {
			return
		}
		user.NewProc("PostMessageW").Call(h, 0x10, 0, 0) // WM_CLOSE, a normal application exit
		for i := 0; i < 40 && oldWindow() != 0; i++ {
			time.Sleep(100 * time.Millisecond)
		}
		if oldWindow() != 0 {
			message(0, "请先从系统托盘退出旧版 Agent 小屏，再打开新版。", 0x30)
			return
		}
		time.Sleep(200 * time.Millisecond)
	}
	a := &desktop{cfg: cfg}
	if err := a.initIdentity(); err != nil {
		if err != userCancelled {
			message(0, "无法建立本机配对信息。请检查当前 Windows 用户的本地应用数据目录。", 0x10)
		}
		return
	}
	if !a.create(windowClassName) {
		message(0, "无法打开 Agent 小屏窗口。", 0x10)
		return
	}
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	defer a.stopLink()
	a.serve(ctx)
	user.NewProc("SetTimer").Call(a.hwnd, 1, 1000, 0)
	showWindow.Call(a.hwnd, 5)
	var m winMessage
	for {
		result, _, _ := getMessage.Call(uintptr(unsafe.Pointer(&m)), 0, 0, 0)
		if int32(result) <= 0 {
			break
		}
		translateMessage.Call(uintptr(unsafe.Pointer(&m)))
		dispatchMessage.Call(uintptr(unsafe.Pointer(&m)))
	}
}
