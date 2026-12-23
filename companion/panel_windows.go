package main

import "fmt"

const (
	windowWidth  = 764
	windowHeight = 596
	bg           = 0x101010
	paper        = 0xffe0a8
	light        = 0xf3f0e8
	gray         = 0xaaa9a5
	pink         = 0xe878d0
	green        = 0xabff84
	orange       = 0xff8709
	line         = 0x353534
	surface      = 0x222221
	hoverColor   = 0x30302e
)

type action int

const (
	none action = iota
	selectAdapter
	copyPair
	showCode
	selectProfile
	toggleRadio
	togglePrivate
	help
	resetPair
	lastAction
)

var areas = [...]box{
	selectAdapter: {353, 224, 373, 50},
	copyPair:      {353, 292, 174, 48},
	showCode:      {540, 292, 186, 48},
	selectProfile: {36, 379, 393, 78},
	toggleRadio:   {443, 379, 283, 78},
	togglePrivate: {36, 489, 421, 49},
	help:          {519, 491, 95, 45},
	resetPair:     {622, 491, 104, 45},
}

type panel struct {
	bridge, ip, network            string
	manualNetwork                  bool
	phone, hidden, private, copied bool
	qr                             [][]bool
	working, waiting, done         int
	focus, hover                   action
	warning                        string
	source, scene                  string
	radio, radioWanted, viaRadio   bool
}

func (p panel) enabled(action action) bool {
	if action == copyPair || action == showCode {
		return p.ip != "" || p.radio
	}
	return action != none
}
func (p panel) hit(x, y int) action {
	for i := selectAdapter; i < lastAction; i++ {
		if p.enabled(i) && areas[i].has(x, y) {
			return i
		}
	}
	return none
}

func (p panel) draw(c *canvas) {
	c.fill(bg)
	c.star(52, 46, 14, pink)
	c.round(box{36, 476, 690, 1}, 0, line)
	bridgeLabel := "Glance 在线"
	bridgeColor := uint32(green)
	switch p.bridge {
	case "paused":
		bridgeLabel = "Glance 已暂停"
		bridgeColor = orange
	case "offline":
		bridgeLabel = "Glance 离线"
		bridgeColor = orange
	}
	c.dot(491, 46, 4, bridgeColor)
	phoneLabel := "等待手机"
	phoneColor := uint32(gray)
	if p.phone {
		phoneLabel = "Wi-Fi 在线"
		if p.viaRadio {
			phoneLabel = "蓝牙在线"
		}
		phoneColor = green
	}
	c.dot(641, 46, 4, phoneColor)

	qrArea := box{36, 85, 274, 274}
	if !p.hidden && len(p.qr) > 0 {
		c.round(qrArea, 22, 0xffffff)
		c.qr(qrArea, p.qr)
	} else {
		c.round(qrArea, 22, 0x1b1b1a)
		if p.phone {
			c.star(173, 170, 30, green)
		} else {
			c.star(173, 170, 30, pink)
		}
	}

	for i := selectAdapter; i < lastAction; i++ {
		a := areas[i]
		if p.focus == i && p.enabled(i) {
			c.round(box{a.x - 4, a.y - 4, a.w + 8, a.h + 8}, 18, pink)
			c.round(box{a.x - 2, a.y - 2, a.w + 4, a.h + 4}, 16, bg)
		}
		fill := uint32(surface)
		if p.hover == i && p.enabled(i) {
			fill = hoverColor
		}
		if i == copyPair && p.enabled(i) {
			fill = paper
			if p.hover == i {
				fill = 0xffedcb
			}
			if p.copied {
				fill = green
			}
		}
		if i <= toggleRadio || p.hover == i {
			c.round(a, 14, fill)
		}
	}
	c.line(695, 246, 701, 252, 2, light)
	c.line(701, 252, 707, 246, 2, light)
	if p.private {
		c.round(box{47, 501, 44, 25}, 13, green)
		c.dot(78, 513, 9, bg)
	} else {
		c.round(box{47, 501, 44, 25}, 13, 0x474744)
		c.dot(60, 513, 9, light)
	}
	profile, detail := "添加到 Glance", "在「我的小屏」中独立设置手机主题"
	if p.source == "phone" {
		profile = "手机小组件   ·   " + p.scene
		detail = "在 Glance 中调整画面，硬件离线不影响同步"
	}
	if p.source == "mirror" {
		profile = "跟随实体屏   ·   " + p.scene
		detail = "点击添加独立的手机小组件"
	}
	c.label(box{54, 388, 342, 29}, profile, 16, 650, light, false)
	c.label(box{54, 418, 360, 27}, detail, 13, 400, gray, false)
	c.line(399, 414, 405, 420, 2, light)
	c.line(405, 420, 411, 414, 2, light)
	bt, desc, col := "开启蓝牙", "局域网无法互访时可用", uint32(gray)
	if p.radio {
		bt, desc, col = "蓝牙已开启", "先在系统配对，手机可切换到蓝牙", green
	} else if p.radioWanted {
		bt, desc, col = "蓝牙暂不可用", "打开电脑蓝牙后自动重试", orange
	}
	c.dot(466, 403, 4, col)
	c.label(box{481, 388, 195, 29}, bt, 16, 650, light, false)
	c.label(box{462, 418, 254, 27}, desc, 13, 400, gray, false)
	if p.radioWanted {
		c.round(box{662, 392, 44, 25}, 13, green)
		c.dot(693, 404, 9, bg)
	} else {
		c.round(box{662, 392, 44, 25}, 13, 0x474744)
		c.dot(675, 404, 9, light)
	}

	c.label(box{81, 22, 245, 48}, "Agent 小屏", 23, 700, light, false)
	c.label(box{503, 26, 126, 40}, bridgeLabel, 14, 500, light, false)
	c.label(box{653, 26, 78, 40}, phoneLabel, 14, 500, light, false)

	title := "连接你的手机"
	line1 := "让手机和电脑连上同一 Wi-Fi。"
	line2 := "在手机打开「Agent 小屏」扫码，无需填写 IP。"
	if p.radio && p.ip == "" {
		line1 = "先在系统蓝牙设置中配对手机和电脑。"
		line2 = "在手机打开「Agent 小屏」，扫描左侧二维码。"
	}
	if p.phone {
		title = "手机已连接"
		line1 = fmt.Sprintf("%d 个进行中   ·   %d 个需要你   ·   %d 个已完成", p.working, p.waiting, p.done)
		line2 = "在安卓桌面添加「Agent 小屏」小组件。"
	}
	if p.bridge == "offline" {
		title = "请打开 Glance"
		line1 = "还没有读到电脑上的 Agent 状态。"
		line2 = "可以先配对手机，Glance 启动后会自动同步。"
	} else if p.bridge == "paused" {
		title = "Glance 已暂停"
		line1 = "在电脑的 Glance 里恢复同步后，"
		line2 = "手机会自动显示最新状态。"
	}
	if p.ip == "" && !p.radio {
		title = "等待网络连接"
		line1 = "连接 Wi-Fi 或网线后会自动生成二维码。"
		line2 = "也可以在下方开启蓝牙，直接连接手机。"
		if p.warning != "" {
			line1 = p.warning
			line2 = "从下方切换网卡，或稍后再试。"
		}
	}
	if p.hidden || len(p.qr) == 0 {
		txt, sub := "已隐藏", "点击「显示二维码」重新查看"
		col := uint32(paper)
		if p.phone {
			txt = "all set."
			sub = "配对成功，二维码已隐藏"
			col = green
		}
		if p.ip == "" && !p.radio {
			txt = "未连接"
			sub = "正在检测网卡"
		}
		c.label(box{44, 214, 258, 50}, txt, 32, 700, col, true)
		c.label(box{44, 269, 258, 26}, sub, 14, 400, gray, true)
	}
	c.label(box{352, 85, 378, 52}, title, 32, 700, paper, false)
	c.label(box{353, 145, 381, 29}, line1, 15, 400, light, false)
	c.label(box{353, 174, 381, 29}, line2, 15, 400, light, false)
	adapterLabel := "自动选择网络"
	if p.ip == "" {
		adapterLabel = "正在查找可用网络"
		if p.radio {
			adapterLabel = "仅蓝牙   ·   等待网络"
		}
	} else if p.manualNetwork {
		adapterLabel = p.ip
	}
	c.label(box{370, 224, 219, 50}, adapterLabel, 16, 600, light, false)
	c.label(box{591, 224, 92, 50}, p.network, 13, 400, gray, true)
	button := "复制配对串"
	if p.copied {
		button = "已复制"
	}
	code := "隐藏二维码"
	if p.hidden {
		code = "显示二维码"
	}
	fg, alt := uint32(bg), uint32(light)
	if p.ip == "" && !p.radio {
		fg = gray
		alt = gray
	}
	c.label(areas[copyPair], button, 15, 700, fg, true)
	c.label(areas[showCode], code, 15, 600, alt, true)
	c.label(box{104, 489, 78, 49}, "隐私模式", 16, 600, light, false)
	msg := "开启后隐藏项目名、标题和原因"
	if p.private {
		msg = "已隐藏项目名、标题和原因"
	}
	c.label(box{194, 489, 265, 49}, msg, 13, 400, gray, false)
	c.label(areas[help], "连接帮助", 14, 500, light, true)
	c.label(areas[resetPair], "重置配对", 14, 500, light, true)
	footer := "最小化到托盘后继续同步，关闭窗口即停止。"
	if !p.hidden && (p.ip != "" || p.radio) {
		footer = "二维码和配对串可读取状态，请勿分享。最小化后继续同步，关闭窗口即停止。"
	}
	if p.copied {
		footer = "配对串已复制，请只粘贴到自己的手机。"
	}
	c.label(box{47, 540, 683, 28}, footer, 13, 400, gray, false)
	flushGDI.Call()
}
