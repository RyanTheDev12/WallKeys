package main

import (
	"crypto/rand"
	"crypto/sha1"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"sync"
	"time"
)

// App holds the live configuration. config.json is the single source of truth:
// the editor writes it, hand edits are picked up automatically (mtime check).
type App struct {
	mu        sync.RWMutex
	path      string
	iconsDir  string
	cfg       map[string]any
	public    []byte // config without the "agent" section, as served to tablets
	version   string
	mtime     time.Time
	editorKey string
	port      int // port actually listening (may differ from config until restart)

	actMu    sync.Mutex
	activity []activity

	pair pairing
}

type activity struct {
	Time   string `json:"time"`
	Source string `json:"source"`
	What   string `json:"what"`
	OK     bool   `json:"ok"`
	Error  string `json:"error,omitempty"`
}

func randomToken(n int) string {
	b := make([]byte, n)
	_, _ = rand.Read(b)
	return base64.RawURLEncoding.EncodeToString(b)
}

func newApp(path string) (*App, bool, error) {
	a := &App{path: path, iconsDir: filepath.Join(filepath.Dir(path), "icons")}
	_ = os.MkdirAll(a.iconsDir, 0o755)
	created := false
	if _, err := os.Stat(path); errors.Is(err, os.ErrNotExist) {
		var cfg map[string]any
		def, _ := assets.ReadFile("defaults/config.json")
		if err := json.Unmarshal(def, &cfg); err != nil {
			return nil, false, err
		}
		obj(cfg["agent"])["token"] = randomToken(18)
		if err := a.save(cfg); err != nil {
			return nil, false, err
		}
		created = true
	}
	if err := a.load(); err != nil {
		return nil, false, fmt.Errorf("%s: %w", path, err)
	}
	return a, created, nil
}

func (a *App) load() error {
	st, err := os.Stat(a.path)
	if err != nil {
		return err
	}
	b, err := os.ReadFile(a.path)
	if err != nil {
		return err
	}
	var cfg map[string]any
	if err := json.Unmarshal(b, &cfg); err != nil {
		return fmt.Errorf("invalid JSON: %w", err)
	}
	if err := a.set(cfg); err != nil {
		return err
	}
	a.mu.Lock()
	a.mtime = st.ModTime()
	a.mu.Unlock()
	return nil
}

// refresh reloads config.json if it was edited outside the app.
func (a *App) refresh() {
	st, err := os.Stat(a.path)
	if err != nil {
		return
	}
	a.mu.RLock()
	same := st.ModTime().Equal(a.mtime)
	a.mu.RUnlock()
	if !same {
		if err := a.load(); err != nil {
			logf("config reload failed: %v", err)
			a.mu.Lock()
			a.mtime = st.ModTime() // don't spam the log; keep last good config
			a.mu.Unlock()
		} else {
			logf("config.json changed on disk, reloaded")
		}
	}
}

func validateConfig(cfg map[string]any) error {
	agent := obj(cfg["agent"])
	if agent == nil || str(agent["token"]) == "" {
		return badRequest("agent.token must be set")
	}
	if p := num(agent["port"], 8765); p < 1 || p > 65535 {
		return badRequest("agent.port must be 1-65535")
	}
	pcIDs := map[string]bool{}
	for i, p := range anyList(cfg["pcs"]) {
		pm := obj(p)
		if pm == nil || str(pm["id"]) == "" || str(pm["host"]) == "" {
			return badRequest("linked PC %d needs an id and host", i+1)
		}
		if pcIDs[str(pm["id"])] {
			return badRequest("duplicate PC id '%s'", str(pm["id"]))
		}
		pcIDs[str(pm["id"])] = true
	}
	pages, ok := cfg["pages"].([]any)
	if !ok || len(pages) == 0 {
		return badRequest("config needs at least one page")
	}
	seen := map[string]bool{}
	for i, p := range pages {
		pm := obj(p)
		if pm == nil {
			return badRequest("page %d is not an object", i+1)
		}
		id := str(pm["id"])
		if id == "" {
			return badRequest("page %d has no id", i+1)
		}
		if id == "back" {
			return badRequest("'back' is reserved and can't be a page id")
		}
		if seen[id] {
			return badRequest("duplicate page id '%s'", id)
		}
		seen[id] = true
		if b, ok := pm["buttons"]; ok {
			if _, ok := b.([]any); !ok {
				return badRequest("page '%s': buttons must be a list", id)
			}
		}
	}
	return nil
}

func (a *App) set(cfg map[string]any) error {
	if err := validateConfig(cfg); err != nil {
		return err
	}
	pub := make(map[string]any, len(cfg))
	for k, v := range cfg {
		if k != "agent" {
			pub[k] = v
		}
	}
	pb, err := json.Marshal(pub)
	if err != nil {
		return err
	}
	sum := sha1.Sum(pb)
	a.mu.Lock()
	a.cfg, a.public, a.version = cfg, pb, hex.EncodeToString(sum[:6])
	a.mu.Unlock()
	return nil
}

func (a *App) save(cfg map[string]any) error {
	if err := validateConfig(cfg); err != nil {
		return err
	}
	data, err := json.MarshalIndent(cfg, "", "  ")
	if err != nil {
		return err
	}
	_ = os.MkdirAll(filepath.Dir(a.path), 0o755)
	tmp := a.path + ".tmp"
	if err := os.WriteFile(tmp, data, 0o644); err != nil {
		return err
	}
	if err := os.Rename(tmp, a.path); err != nil {
		return err
	}
	if err := a.set(cfg); err != nil {
		return err
	}
	if st, err := os.Stat(a.path); err == nil {
		a.mu.Lock()
		a.mtime = st.ModTime()
		a.mu.Unlock()
	}
	return nil
}

// snapshot returns a deep copy of the full config.
func (a *App) snapshot() map[string]any {
	a.mu.RLock()
	b, _ := json.Marshal(a.cfg)
	a.mu.RUnlock()
	var m map[string]any
	_ = json.Unmarshal(b, &m)
	return m
}

func (a *App) agentSettings() (token string, port int, bind string, allowShell bool) {
	a.mu.RLock()
	defer a.mu.RUnlock()
	ag := obj(a.cfg["agent"])
	token = str(ag["token"])
	port = int(num(ag["port"], 8765))
	bind = str(ag["bind"])
	if bind == "" {
		bind = "0.0.0.0"
	}
	allowShell, _ = ag["allow_shell"].(bool)
	return
}

func (a *App) record(source, what string, err error) {
	e := activity{Time: time.Now().Format("15:04:05"), Source: source, What: what, OK: err == nil}
	if err != nil {
		e.Error = err.Error()
		logf("%s: %s -> %v", source, what, err)
	} else {
		logf("%s: %s", source, what)
	}
	a.actMu.Lock()
	a.activity = append(a.activity, e)
	if len(a.activity) > 200 {
		a.activity = a.activity[len(a.activity)-200:]
	}
	a.actMu.Unlock()
}

func (a *App) recentActivity() []activity {
	a.actMu.Lock()
	defer a.actMu.Unlock()
	out := make([]activity, len(a.activity))
	for i := range a.activity {
		out[len(a.activity)-1-i] = a.activity[i]
	}
	return out
}
