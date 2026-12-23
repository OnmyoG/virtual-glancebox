package main

import "encoding/json"

type glanceDisplay struct {
	ID      string `json:"id"`
	Work    string `json:"work_now"`
	Standby string `json:"standby_now"`
	Display struct {
		On *bool `json:"screen_on"`
	} `json:"display"`
}

type telemetry struct {
	Devices  []glanceDisplay  `json:"devices"`
	Settings []deviceSettings `json:"-"`
	Load     json.RawMessage  `json:"load"`
	Power    json.RawMessage  `json:"power"`
	Quota    json.RawMessage  `json:"quota"`
	Quotas   json.RawMessage  `json:"quotas"`
	Today    json.RawMessage  `json:"agents_today"`
}

// This is the only non-session data sent to Android. Never send entire
// /api/state records, device identifiers, names, quotas' plan details or paths.
type phoneScreen struct {
	Source     string `json:"source"`
	Work       string `json:"work"`
	Idle       string `json:"idle"`
	Hidden     bool   `json:"hidden,omitempty"`
	Off        bool   `json:"off,omitempty"`
	CPU        []int  `json:"cpu,omitempty"`
	RAM        []int  `json:"ram,omitempty"`
	Charge     *int   `json:"charge,omitempty"`
	Charging   bool   `json:"charging,omitempty"`
	Used       *int   `json:"used,omitempty"`
	Remaining  bool   `json:"remaining,omitempty"`
	ResetHours int    `json:"resetHours,omitempty"`
	Done       int    `json:"done"`
	Minutes    int    `json:"minutes"`
}

var workNames = map[string]string{
	"card": "对话卡片", "fireflies": "萤火虫", "storm": "Agent 天气", "sand": "流沙", "boxes": "推箱子",
	"glow": "余光", "desk": "工作台", "stream": "代码流", "poster": "海报", "buoys": "浮标",
}
var standbyNames = map[string]string{
	"clock": "时钟", "system": "系统状态", "sky": "天空", "words": "文字钟", "lava": "熔岩灯",
	"rain": "代码雨", "garden": "花园", "tank": "鱼缸", "quota": "订阅额度表", "power": "电源",
}

func boundedSeries(raw []float64) []int {
	if len(raw) > 45 {
		raw = raw[len(raw)-45:]
	}
	out := make([]int, 0, len(raw))
	for _, v := range raw {
		out = append(out, int(min(100, max(0, v))+.5))
	}
	return out
}

func (g *telemetry) screen() *phoneScreen {
	result := &phoneScreen{Source: "default", Work: "fireflies", Idle: "tank"}
	var selected glanceDisplay
	var pref deviceSettings
	// Prefer the independent phone profile. If it is absent, follow the first
	// Glance panel, including its current carousel step.
	for _, d := range g.Devices {
		if selected.ID == "" || d.ID == phoneProfileID {
			selected = d
		}
	}
	for _, d := range g.Settings {
		if d.virtual() && selected.ID != phoneProfileID {
			// Glance can take a little time to reload a newly added profile.
			selected = glanceDisplay{ID: phoneProfileID}
		}
		if selected.ID == d.ID {
			pref = d
		}
	}
	if selected.ID == phoneProfileID {
		result.Source = "phone"
	} else if selected.ID != "" {
		result.Source = "mirror"
		result.Off = selected.Display.On != nil && !*selected.Display.On
	}
	if workNames[selected.Work] == "" {
		selected.Work = pref.Work
	}
	if standbyNames[selected.Standby] == "" {
		selected.Standby = pref.Standby
	}
	if workNames[selected.Work] != "" {
		result.Work = selected.Work
	}
	if standbyNames[selected.Standby] != "" {
		result.Idle = selected.Standby
	}
	result.Hidden = pref.Hidden
	if result.Work == "desk" || result.Work == "buoys" || result.Work == "poster" || result.Idle == "system" || result.Idle == "lava" {
		var load struct{ CPU, Mem []float64 }
		if json.Unmarshal(g.Load, &load) == nil {
			result.CPU = boundedSeries(load.CPU)
			result.RAM = boundedSeries(load.Mem)
		}
	}
	if result.Idle == "power" {
		var p struct {
			Pct      *int
			Charging bool
		}
		if json.Unmarshal(g.Power, &p) == nil && p.Pct != nil && *p.Pct >= 0 && *p.Pct <= 100 {
			result.Charge = p.Pct
			result.Charging = p.Charging
		}
	}
	if result.Idle == "quota" {
		// Subscription display is opt-in on the PC. "off" stays private even if
		// the desktop keeps cached historical readings for an account.
		raw := g.Quota
		if pref.Provider != "" && pref.Provider != "codex" {
			var providers map[string]json.RawMessage
			_ = json.Unmarshal(g.Quotas, &providers)
			raw = providers[pref.Provider]
		}
		var q struct {
			Off  bool
			Week struct {
				Used *float64
				Left float64
			}
		}
		if json.Unmarshal(raw, &q) == nil && !q.Off && q.Week.Used != nil {
			pct := int(min(100, max(0, *q.Week.Used)) + .5)
			result.Used = &pct
			result.Remaining = pref.Remaining == "left"
			result.ResetHours = int(min(744, max(0, q.Week.Left+3599)/3600))
		}
	}
	if result.Idle == "tank" || result.Idle == "garden" || result.Work == "sand" {
		var rows []struct{ Done, Minutes int }
		if json.Unmarshal(g.Today, &rows) == nil {
			for _, r := range rows {
				result.Done = min(99999, result.Done+min(99999, max(0, r.Done)))
				result.Minutes = min(99999, result.Minutes+min(99999, max(0, r.Minutes)))
			}
		}
	}
	return result
}
