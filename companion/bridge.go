package main

import (
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
	"unicode"
	"unicode/utf8"
)

const (
	pollPeriod      = time.Second
	freshFor        = 7 * time.Second
	conventionalURL = "http://127.0.0.1:58765/api/state"
	maxBody         = 2 << 20
	maxSessions     = 64
)

// Only this allowlist crosses the phone connection. The bridge's full response
// contains local files, device info, settings, and other unrelated fields.
type session struct {
	ID        string `json:"id"`
	Source    string `json:"source"`
	Project   string `json:"project"`
	Title     string `json:"title"`
	State     string `json:"state"`
	Detail    string `json:"detail"`
	Elapsed   int    `json:"elapsed"`
	Age       int    `json:"age"`
	Completed int    `json:"completed"`
	Total     int    `json:"total"`
	Agents    int    `json:"agents"`
}
type snapshot struct {
	Version  int          `json:"v"`
	Status   string       `json:"status"`
	Sessions []session    `json:"sessions"`
	Screen   *phoneScreen `json:"screen,omitempty"`
}
type inputRow struct {
	session
	Action string `json:"action"`
}
type glanceState struct {
	telemetry
	Product  string     `json:"product"`
	Paused   bool       `json:"paused"`
	Sessions []inputRow `json:"sessions"`
	// "connected" describes the physical Glance display, not the bridge.
}

func emptySnapshot(status string) snapshot {
	return snapshot{Version: 1, Status: status, Sessions: []session{}}
}

var (
	sourceName      = regexp.MustCompile(`^[a-zA-Z0-9][a-zA-Z0-9 _.-]{0,31}$`)
	longSecret      = regexp.MustCompile(`(?i)(?:sk-|gh[pousr]_|github_pat_|AKIA|xox[baprs]-|AIza|eyJ)[\w./+_=-]{6,}|[A-Za-z0-9_+/-]{40,}={0,2}`)
	labeledSecret   = regexp.MustCompile(`(?i)(?:bearer\s+|(?:password|passwd|secret|token|api[ _-]?key|authorization|cookie|密码|口令|密钥|令牌|验证码)["']?\s*[:=：]\s*).*`)
	privateLocation = regexp.MustCompile(`(?i)(?:https?://|file://|[a-z]:[/\\]|\\\\|(?:^|\s)(?:[~.]/|/)[^\s/]+/)[^\s]*|[\w.%+-]+@[\w.-]+\.[A-Za-z]{2,}`)
	rawContent      = regexp.MustCompile("(?i)(?:`|-----BEGIN |(?:^|\\s)(?:cmd(?:\\.exe)? /|powershell(?:\\.exe)? |pwsh |bash |curl |wget |git |npm |python[0-9.]* |rm |sudo |ssh |node |npx |docker |\\$ |diff --git|@@ -)|\\{\\s*\"|(?:^|\\s)(?:const|let|function|func|class|import|package|var)\\s+\\w+|<script|=>|;\\s*\\}|[/\\\\]\\.env)")
)

func trimBytes(s string, limit int) string {
	if len(s) <= limit {
		return s
	}
	n := limit - len("…")
	for n > 0 && !utf8.RuneStart(s[n]) {
		n--
	}
	return strings.TrimSpace(s[:n]) + "…"
}

func displayText(s string, limit int) string {
	s = strings.TrimSpace(s)
	if s == "" {
		return ""
	}
	if rawContent.MatchString(s) {
		return "请在电脑上查看"
	}
	// A one-line summary suffices. Never forward subsequent command/output lines.
	if i := strings.IndexAny(s, "\r\n"); i >= 0 {
		s = s[:i]
	}
	s = strings.Map(func(r rune) rune {
		if unicode.IsControl(r) || unicode.Is(unicode.Cf, r) {
			return ' '
		}
		return r
	}, s)
	s = strings.Join(strings.Fields(s), " ")
	for _, pattern := range []*regexp.Regexp{labeledSecret, privateLocation, longSecret} {
		s = pattern.ReplaceAllString(s, "[已隐藏]")
	}
	return trimBytes(s, limit)
}

func sanitize(in glanceState, salt []byte, privacy bool) snapshot {
	if in.Paused {
		return emptySnapshot("paused")
	}
	out := emptySnapshot("ok")
	out.Screen = in.screen()
	if out.Screen.Hidden {
		return out
	}
	for _, row := range in.Sessions {
		if len(out.Sessions) >= maxSessions {
			break
		}
		s := row.session
		switch s.State {
		case "working", "done", "idle":
			s.Detail = ""
		case "waiting", "question", "error", "stale":
			if strings.TrimSpace(s.Detail) == "" {
				s.Detail = row.Action
			}
		default:
			s.State = "stale"
			s.Detail = ""
		}
		mac := hmac.New(sha256.New, salt)
		if s.ID == "" {
			s.ID = s.Source + "\x00" + s.Project + "\x00" + strconv.Itoa(len(out.Sessions))
		}
		mac.Write([]byte(s.Source + "\x00" + s.ID))
		s.ID = hex.EncodeToString(mac.Sum(nil)[:12])
		if !sourceName.MatchString(s.Source) || longSecret.MatchString(s.Source) {
			s.Source = "agent"
		}
		if privacy {
			s.Title = ""
			s.Project = ""
			s.Detail = ""
		} else {
			s.Project = displayText(filepath.Base(strings.TrimSpace(s.Project)), 72)
			if s.Project == "." || s.Project == "\\" {
				s.Project = ""
			}
			s.Title = displayText(s.Title, 96)
			s.Detail = displayText(s.Detail, 160)
		}
		s.Elapsed = max(0, s.Elapsed)
		s.Age = max(0, s.Age)
		s.Total = max(0, s.Total)
		s.Completed = min(max(0, s.Completed), s.Total)
		s.Agents = max(0, s.Agents)
		out.Sessions = append(out.Sessions, s)
	}
	return out
}

func bridgeURL(rawURL string) string {
	u, err := url.Parse(strings.TrimSpace(rawURL))
	if err != nil || u.Scheme != "http" || u.User != nil || u.Port() == "" {
		return ""
	}
	ip, err := netip.ParseAddr(u.Hostname())
	if err != nil || !ip.IsLoopback() {
		return ""
	}
	if port, err := strconv.Atoi(u.Port()); err != nil || port < 1 || port > 65535 {
		return ""
	}
	return "http://" + u.Host + "/api/state"
}

func locateGlance(explicit string) string {
	if explicit != "" {
		full, _ := filepath.Abs(explicit)
		return full
	}
	exe, _ := os.Executable()
	candidates := []string{
		filepath.Join(filepath.Dir(exe), "glance.exe"),
		`D:\Glance\glance.exe`,
		filepath.Join(os.Getenv("LOCALAPPDATA"), "Programs", "Glance", "glance.exe"),
		filepath.Join(os.Getenv("ProgramFiles"), "Glance", "glance.exe"),
		filepath.Join(os.Getenv("LOCALAPPDATA"), "Glance", "glance.exe"),
		runningGlanceCLI(),
	}
	for _, candidate := range candidates {
		if !filepath.IsAbs(candidate) {
			continue
		}
		if info, e := os.Stat(candidate); e == nil && info.Mode().IsRegular() {
			return candidate
		}
	}
	return ""
}

func discoverURL(ctx context.Context, cli string) string {
	if cli == "" {
		return ""
	}
	ctx, cancel := context.WithTimeout(ctx, 3500*time.Millisecond)
	defer cancel()
	cmd := exec.CommandContext(ctx, cli, "console-url")
	cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
	cmd.WaitDelay = 500 * time.Millisecond
	b, err := cmd.Output()
	if err != nil {
		return ""
	}
	return bridgeURL(string(b))
}

// The desktop application is read only through its loopback console. Explicitly
// disable HTTP proxies and redirects, including those inherited from Windows.
func newGlanceClient() *http.Client {
	return &http.Client{
		Timeout:       2100 * time.Millisecond,
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
		Transport:     &http.Transport{IdleConnTimeout: 20 * time.Second, MaxIdleConns: 2},
	}
}

func fetchState(ctx context.Context, client *http.Client, endpoint string) (glanceState, error) {
	var s glanceState
	endpoint = bridgeURL(endpoint)
	if endpoint == "" {
		return s, errors.New("invalid console address")
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return s, err
	}
	resp, err := client.Do(req)
	if err != nil {
		return s, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return s, errors.New("console unavailable")
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, maxBody+1))
	if err != nil || len(body) > maxBody || json.Unmarshal(body, &s) != nil || s.Product != "Glance Bridge" {
		return glanceState{}, errors.New("unexpected console response")
	}
	return s, nil
}

// Only sanitized snapshots live between reads. A privacy change takes effect
// synchronously, including for polls already in progress.
type monitor struct {
	mu      sync.RWMutex
	last    snapshot
	tag     string
	change  chan struct{}
	readAt  time.Time
	privacy bool
	salt    []byte
}

func (m *monitor) snapshot() snapshot {
	m.mu.RLock()
	defer m.mu.RUnlock()
	if m.remainingLocked() <= 0 {
		return emptySnapshot("offline")
	}
	return m.last
}

// Wall clock time catches Windows resume even if the monotonic clock stopped.
func (m *monitor) remainingLocked() time.Duration {
	d := time.Now().UnixMilli() - m.readAt.UnixMilli()
	if d < 0 || d >= freshFor.Milliseconds() {
		return 0
	}
	return freshFor - time.Duration(d)*time.Millisecond
}

// The ETag is a change cursor, not a cache key. Count minutes instead of seconds
// so that the phone may sleep between meaningful updates. Age 299 -> 300 still
// triggers the stale-state boundary. Every response contains the actual seconds.
func tagOf(s snapshot) string {
	rows := append([]session{}, s.Sessions...)
	for i := range rows {
		rows[i].Elapsed /= 60
		rows[i].Age /= 60
	}
	s.Sessions = rows
	data, _ := json.Marshal(s)
	hash := sha256.Sum256(data)
	return `"` + hex.EncodeToString(hash[:16]) + `"`
}

func (m *monitor) replaceLocked(s snapshot) {
	m.last = s
	tag := tagOf(s)
	if tag != m.tag && m.change != nil {
		close(m.change)
		m.change = nil
	}
	m.tag = tag
}

func (m *monitor) poll(ctx context.Context, previous string, limit time.Duration) (snapshot, string, error) {
	deadline := time.Now().Add(limit)
	for {
		m.mu.Lock()
		remaining := m.remainingLocked()
		s, tag := m.last, m.tag
		if remaining <= 0 {
			s = emptySnapshot("offline")
			tag = tagOf(s)
		}
		if m.change == nil {
			m.change = make(chan struct{})
		}
		signal := m.change
		m.mu.Unlock()
		wait := time.Until(deadline)
		if tag != previous || wait <= 0 {
			return s, tag, nil
		}
		if remaining > 0 {
			wait = min(wait, remaining)
		}
		timer := time.NewTimer(wait)
		select {
		case <-ctx.Done():
			timer.Stop()
			return snapshot{}, "", ctx.Err()
		case <-signal:
			timer.Stop()
		case <-timer.C:
		}
	}
}
func (m *monitor) setPrivacy(enabled bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.privacy = enabled
	if enabled {
		rows := append([]session{}, m.last.Sessions...)
		for i := range rows {
			rows[i].Title = ""
			rows[i].Project = ""
			rows[i].Detail = ""
		}
		s := m.last
		s.Sessions = rows
		m.replaceLocked(s)
	}
}
func (m *monitor) publish(s glanceState, err error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.remainingLocked() <= 0 {
		m.tag = ""
	}
	m.readAt = time.Now()
	if err != nil {
		m.replaceLocked(emptySnapshot("offline"))
		return
	}
	m.replaceLocked(sanitize(s, m.salt, m.privacy))
}
func (m *monitor) run(ctx context.Context, explicit string) {
	settings := &configCache{path: glanceSettingsFile()}
	client := newGlanceClient()
	defer client.CloseIdleConnections()
	ticker := time.NewTicker(pollPeriod)
	defer ticker.Stop()
	endpoint := conventionalURL
	var lastCheck time.Time
	for {
		s, err := fetchState(ctx, client, endpoint)
		s.Settings = settings.read()
		m.publish(s, err)
		if err != nil && time.Since(lastCheck) > 15*time.Second {
			lastCheck = time.Now()
			url := discoverURL(ctx, locateGlance(explicit))
			if url == "" {
				url = conventionalURL
			}
			if url != endpoint {
				endpoint = url
				s, err = fetchState(ctx, client, endpoint)
				s.Settings = settings.read()
				m.publish(s, err)
			}
		}
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
		}
	}
}
