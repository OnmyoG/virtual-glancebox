package main

import (
	"context"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"time"

	"github.com/skip2/go-qrcode"
	"golang.org/x/sys/windows"
)

type desktop struct {
	cfg                        options
	hwnd, icon, taskbarCreated uintptr
	tray                       bool
	pressed                    action
	ui                         panel
	id                         identity
	path                       string
	monitor                    *monitor
	phone                      *link
	radio                      *radioService
	radioRetry                 time.Time
	bound                      adapter
	scanAt, copyUntil          time.Time
}

var userCancelled = context.Canceled

func message(h uintptr, text string, flags uint32) int32 {
	result, _ := windows.MessageBox(windows.HWND(h), wide(text), wide("Agent 小屏"), flags)
	return result
}

func (a *desktop) initIdentity() error {
	var err error
	a.path, err = identityFile()
	if err != nil {
		return err
	}
	a.id, err = loadIdentity(a.path)
	if err != nil {
		if !os.IsNotExist(err) && message(0, "无法读取之前保存的配对信息。重新配对将让旧手机失去访问权限，是否继续？", 0x134) != 6 {
			return userCancelled
		}
		a.id, err = newIdentity()
		if err != nil {
			return err
		}
		if err = saveIdentity(a.path, a.id); err != nil {
			return err
		}
	}
	if err = a.id.upgradeWiFi(a.path); err != nil {
		return err
	}
	a.id.Privacy = a.id.Privacy || a.cfg.private
	a.monitor = &monitor{privacy: a.id.Privacy, salt: a.id.IDSalt}
	a.ui = panel{bridge: "offline", private: a.id.Privacy}
	return nil
}

func (a *desktop) serve(ctx context.Context) {
	go a.monitor.run(ctx, a.cfg.cli)
	if a.id.Bluetooth {
		a.startRadio(false)
	}
	a.checkNetwork()
}

func (a *desktop) stopLink() {
	a.radio.close()
	a.radio = nil
	a.ui.radio = false
	a.stopWiFi()
}
func (a *desktop) stopWiFi() {
	a.phone.close()
	a.phone = nil
	a.ui.ip = ""
	a.ui.network = ""
	a.ui.qr = nil
	a.ui.copied = false
	a.ui.phone = a.radio.connected()
	if !a.ui.phone {
		a.ui.hidden = false
	}
	a.ui.warning = ""
	a.updateCode()
}

func (a *desktop) pairCode() string {
	mac := ""
	if a.radio != nil && !a.radio.failed.Load() {
		mac = a.radio.mac
	}
	return a.id.dualCode(a.ui.ip, mac)
}

func (a *desktop) updateCode() {
	a.ui.qr = nil
	a.ui.radio = a.radio != nil && !a.radio.failed.Load()
	a.ui.radioWanted = a.id.Bluetooth
	code := a.pairCode()
	if code == "" {
		return
	}
	q, err := qrcode.New(code, qrcode.Medium)
	if err != nil {
		a.ui.warning = "无法生成配对码。"
		return
	}
	a.ui.qr = q.Bitmap()
}

func (a *desktop) startRadio(explain bool) bool {
	a.radio.close()
	a.radio = nil
	a.radioRetry = time.Now().Add(25 * time.Second)
	radio, e := openRadio(a.id, a.monitor)
	if e != nil {
		a.updateCode()
		if explain {
			message(a.hwnd, e.Error(), 0x30)
		}
		return false
	}
	a.radio = radio
	a.updateCode()
	return true
}

func (a *desktop) changeRadio() {
	next := a.id
	next.Bluetooth = !next.Bluetooth
	if next.Bluetooth {
		if !a.startRadio(true) {
			return
		}
		if !a.save(next) {
			a.radio.close()
			a.radio = nil
		}
	} else if a.save(next) {
		a.radio.close()
		a.radio = nil
	}
	a.ui.copied = false
	a.ui.hidden = false
	a.updateCode()
}

func (a *desktop) profiles() {
	configured := false
	prefs := configCache{path: glanceSettingsFile()}
	for _, d := range prefs.read() {
		if d.virtual() {
			configured = true
		}
	}
	if configured {
		choice := a.popup([]string{"打开 Glance，前往「我的小屏」", "如何更换手机画面？", "从 Glance 移除手机小组件…"}, -1, false)
		switch choice {
		case 0:
			cli := locateGlance(a.cfg.cli)
			if cli != "" {
				gui := filepath.Join(filepath.Dir(cli), "glance-desktop.exe")
				cmd := exec.Command(gui)
				if cmd.Start() == nil {
					go cmd.Wait()
					return
				}
			}
			message(a.hwnd, "请手动打开 Glance，选择「我的小屏」下的「手机小组件」。", 0x40)
			return
		case 1:
			message(a.hwnd, profileHelp, 0x40)
			return
		case 2:
			if message(a.hwnd, "移除手机的独立主题设置？手机将跟随第一块实体屏。实体屏配对和设置不变。", 0x134) != 6 {
				return
			}
		default:
			return
		}
	} else if message(a.hwnd, "在 Glance 中添加「手机小组件」？\n\n可以独立选择工作画面、待机画面和轮播。Glance 会将软件小屏标为硬件离线，手机连接状态请看这里。将先加密备份原设置。", 0x24) != 6 {
		return
	}
	if err := changePhoneProfile(a.path, !configured); err != nil {
		message(a.hwnd, "未能修改手机小屏配置。\n"+err.Error(), 0x30)
	} else if !configured {
		message(a.hwnd, profileHelp, 0x40)
	}
}

func (a *desktop) bind(item adapter) {
	a.stopWiFi()
	l, err := openAdapterLink(item, a.cfg.port, a.id, a.monitor)
	if err != nil {
		a.ui.warning = "无法监听端口 " + strconv.Itoa(a.cfg.port) + "，请检查端口占用。"
		return
	}
	a.phone = l
	a.bound = item
	a.ui.ip = l.address
	a.ui.network = item.name
	a.updateCode()
}

func (a *desktop) available() []adapter {
	if a.cfg.ip == "127.0.0.1" {
		return []adapter{{name: "本机测试", ip: "127.0.0.1"}}
	}
	return networks()
}

func (a *desktop) selectedNetwork(items []adapter) (adapter, bool) {
	// A command-line bind is strict. A saved preference can become stale
	// when Windows renews its lease, so fall back to automatic selection.
	if a.cfg.ip != "" {
		return chooseNetwork(items, a.cfg.ip)
	}
	if a.id.Preferred != "" {
		if item, ok := chooseNetwork(items, a.id.Preferred); ok {
			return item, true
		}
	}
	return chooseNetwork(items, "")
}

func (a *desktop) manualNetwork(ip string) bool {
	if a.cfg.ip != "" {
		return ip == a.cfg.ip
	}
	return ip != "" && ip == a.id.Preferred
}

func (a *desktop) checkNetwork() {
	a.scanAt = time.Now()
	if a.id.Bluetooth && (a.radio == nil || a.radio.failed.Load()) && time.Now().After(a.radioRetry) {
		a.startRadio(false)
	}
	item, ok := a.selectedNetwork(a.available())
	a.ui.manualNetwork = a.manualNetwork(item.ip)
	if !ok {
		if a.phone != nil {
			a.stopWiFi()
		}
		if a.cfg.ip != "" {
			a.ui.warning = "启动参数指定的网卡已断开。"
		}
		return
	}
	if a.phone == nil || a.phone.failed.Load() || a.bound.onLink != item.onLink || a.bound.ip != item.ip {
		a.bind(item)
	}
}

func (a *desktop) tick() {
	old := a.ui
	if time.Since(a.scanAt) >= 6*time.Second {
		a.checkNetwork()
	}
	state := a.monitor.snapshot()
	a.ui.bridge = state.Status
	a.ui.viaRadio = a.radio.connected()
	a.ui.phone = a.ui.viaRadio || a.phone != nil && a.phone.connected()
	if state.Screen != nil {
		a.ui.source = state.Screen.Source
		a.ui.scene = workNames[state.Screen.Work] + "   /   " + standbyNames[state.Screen.Idle]
		if state.Screen.Hidden {
			a.ui.scene = "仅待机   /   " + standbyNames[state.Screen.Idle]
		}
	}
	if !old.phone && a.ui.phone {
		a.ui.hidden = true
	}
	a.ui.working, a.ui.waiting, a.ui.done = 0, 0, 0
	for _, row := range state.Sessions {
		switch row.State {
		case "working":
			a.ui.working++
		case "error", "waiting", "question":
			a.ui.waiting++
		case "done":
			a.ui.done++
		}
	}
	if time.Now().After(a.copyUntil) {
		a.ui.copied = false
	}
	if a.ui.bridge != old.bridge || a.ui.phone != old.phone || a.ui.ip != old.ip || a.ui.working != old.working || a.ui.done != old.done || a.ui.waiting != old.waiting || a.ui.warning != old.warning || a.ui.copied != old.copied ||
		a.ui.scene != old.scene || a.ui.source != old.source || a.ui.radio != old.radio || a.ui.viaRadio != old.viaRadio {
		a.refresh()
	}
}

func (a *desktop) save(id identity) bool {
	if err := saveIdentity(a.path, id); err != nil {
		message(a.hwnd, "无法保存设置，未应用更改。请检查当前 Windows 用户的本地应用数据目录。", 0x10)
		return false
	}
	a.id = id
	return true
}
func (a *desktop) reset() {
	if message(a.hwnd, "要重置所有手机的配对吗？\n\n原来的二维码和配对串将失效。请用新的二维码重新连接。", 0x134) != 6 {
		return
	}
	id, err := newIdentity()
	if err != nil {
		message(a.hwnd, "无法生成新配对信息。", 0x10)
		return
	}
	id.Preferred = a.id.Preferred
	id.Privacy = a.id.Privacy
	id.Bluetooth = a.id.Bluetooth
	if !a.save(id) {
		return
	}
	a.stopLink()
	a.radioRetry = time.Time{}
	a.monitor.mu.Lock()
	a.monitor.salt = id.IDSalt
	a.monitor.replaceLocked(emptySnapshot("offline"))
	a.monitor.mu.Unlock()
	a.checkNetwork()
}

const profileHelp = "在 Glance 的「我的小屏」展开「手机小组件」。选好待机画面、工作画面或轮播，手机即可同步。若没有看到新增条目，请重新打开「我的小屏」。\n\nGlance 的硬件离线提示只表示没有连接实体设备。手机的连接状态显示在 Agent 小屏窗口右上角。请勿对手机配置使用重置或固件升级。"
const helpText = "手机和电脑接入同一 Wi-Fi，打开 Glance 和 Agent 小屏，在安卓手机上扫码即可连接。无需填写 IP。电脑换网络后，请扫描新二维码。\n\n若 Wi-Fi 禁止设备互访，可让电脑连接手机热点，或在系统设置中配对蓝牙，点击本窗口的「开启蓝牙」后重新扫码。可以在手机「设置 → 连接方式」切换到蓝牙。\n\n" + profileHelp + "\n\n隐私模式会隐藏项目名、标题和原因。重置配对会使两种连接的旧二维码失效。"

func (a *desktop) activate(id action) {
	if !a.ui.enabled(id) {
		return
	}
	switch id {
	case toggleRadio:
		a.changeRadio()
	case selectProfile:
		a.profiles()
	case selectAdapter:
		choices := a.available()
		labels := []string{"自动选择（优先 Wi-Fi）"}
		checked := 0
		for i, item := range choices {
			labels = append(labels, item.name+"     "+item.ip)
			if a.manualNetwork(item.ip) {
				checked = i + 1
			}
		}
		if len(choices) == 0 {
			message(a.hwnd, "未找到可用的局域网 IPv4 地址。请连接 Wi-Fi 或网线。", 0x40)
			return
		}
		selected := a.popup(labels, checked, true)
		if selected < 0 || selected >= len(labels) {
			return
		}
		next := a.id
		next.Preferred = ""
		if selected > 0 {
			next.Preferred = choices[selected-1].ip
		}
		if a.save(next) {
			a.cfg.ip = ""
			a.checkNetwork()
		}
	case copyPair:
		if a.pairCode() == "" {
			return
		}
		if copySecret(a.hwnd, a.pairCode()) {
			a.ui.copied = true
			a.copyUntil = time.Now().Add(4 * time.Second)
		} else {
			message(a.hwnd, "剪贴板暂时不可用。请稍后再试或直接扫码。", 0x30)
		}
	case showCode:
		a.ui.hidden = !a.ui.hidden
	case togglePrivate:
		next := a.id
		next.Privacy = !next.Privacy
		if a.save(next) {
			a.monitor.setPrivacy(next.Privacy)
			a.ui.private = next.Privacy
		}
	case help:
		message(a.hwnd, helpText, 0x40)
	case resetPair:
		a.reset()
	}
	a.refresh()
}
