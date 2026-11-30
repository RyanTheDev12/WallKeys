package main

import (
	"crypto/subtle"
	"encoding/json"
	"errors"
	"io"
	"io/fs"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"
)

func (a *App) routes() http.Handler {
	mux := http.NewServeMux()

	// ---- Tablet API (token auth, LAN) — same contract as the original Python agent
	mux.HandleFunc("GET /ping", func(w http.ResponseWriter, r *http.Request) {
		host, _ := os.Hostname()
		writeJSON(w, 200, map[string]any{"ok": true, "app": "WallKeys", "build": buildVersion, "name": host, "pairing": true,
			"macs": macAddresses()})
	})
	mux.HandleFunc("GET /config", a.portal(func(w http.ResponseWriter, r *http.Request) {
		a.mu.RLock()
		b := a.public
		a.mu.RUnlock()
		w.Header().Set("Content-Type", "application/json")
		w.Header().Set("Cache-Control", "no-store")
		_, _ = w.Write(b)
	}))
	mux.HandleFunc("GET /stats", a.portal(func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, 200, systemStats())
	}))
	mux.HandleFunc("GET /version", a.portal(func(w http.ResponseWriter, r *http.Request) {
		a.mu.RLock()
		v := a.version
		a.mu.RUnlock()
		writeJSON(w, 200, map[string]any{"version": v})
	}))
	mux.HandleFunc("GET /icons/{name}", func(w http.ResponseWriter, r *http.Request) {
		if !a.tokenOK(r) && !(isLocal(r) && a.editorKeyOK(r, true)) {
			writeErr(w, 401, "bad token")
			return
		}
		a.serveIcon(w, r, r.PathValue("name"))
	})
	mux.HandleFunc("POST /action", a.portal(func(w http.ResponseWriter, r *http.Request) {
		var act map[string]any
		if err := json.NewDecoder(io.LimitReader(r.Body, 1<<20)).Decode(&act); err != nil {
			writeErr(w, 400, "bad JSON")
			return
		}
		_, _, _, allow := a.agentSettings()
		var err error
		if pc, ok := findPC(pcList(a.snapshot()), str(act["pc"])); ok {
			err = forwardPC(pc, act) // relay to a linked PC
		} else {
			err = runPC(act, allow) // no "pc", or it names this PC
		}
		a.record(remoteIP(r), describeAction(act), err)
		writeActionResult(w, err)
	}))

	a.pairRoutes(mux)

	// ---- Local-only: second instance asks this one to show the editor
	mux.HandleFunc("POST /local/open-editor", func(w http.ResponseWriter, r *http.Request) {
		if !isLocal(r) || r.Header.Get("X-WallKeys-Local") != "1" {
			writeErr(w, 403, "forbidden")
			return
		}
		go a.openEditor()
		writeJSON(w, 200, map[string]any{"ok": true})
	})

	// ---- Editor UI (loopback only)
	web, _ := fs.Sub(assets, "web")
	files := http.StripPrefix("/editor/", http.FileServer(http.FS(web)))
	mux.HandleFunc("GET /editor/", func(w http.ResponseWriter, r *http.Request) {
		if !isLocal(r) {
			writeErr(w, 403, "the editor is only available on this PC")
			return
		}
		w.Header().Set("Cache-Control", "no-store")
		files.ServeHTTP(w, r)
	})
	mux.HandleFunc("GET /{$}", func(w http.ResponseWriter, r *http.Request) {
		if isLocal(r) {
			http.Redirect(w, r, "/editor/", http.StatusFound)
			return
		}
		writeJSON(w, 200, map[string]any{"app": "WallKeys"})
	})

	ed := func(h http.HandlerFunc) http.HandlerFunc {
		return func(w http.ResponseWriter, r *http.Request) {
			if !isLocal(r) || !a.editorKeyOK(r, false) {
				writeErr(w, 403, "editor session expired - reopen the editor from the tray icon")
				return
			}
			h(w, r)
		}
	}
	a.pairEditorRoutes(mux, ed)
	a.pcRoutes(mux, ed)
	mux.HandleFunc("GET /api/state", ed(a.apiState))
	mux.HandleFunc("PUT /api/config", ed(a.apiSaveConfig))
	mux.HandleFunc("GET /api/icons", ed(a.apiListIcons))
	mux.HandleFunc("POST /api/icons", ed(a.apiUploadIcon))
	mux.HandleFunc("DELETE /api/icons/{name}", ed(a.apiDeleteIcon))
	mux.HandleFunc("POST /api/test", ed(a.apiTest))
	mux.HandleFunc("POST /api/ha/entities", ed(a.apiHAEntities))
	mux.HandleFunc("POST /api/obs/lists", ed(a.apiOBSLists))
	mux.HandleFunc("GET /api/activity", ed(func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, 200, a.recentActivity())
	}))
	mux.HandleFunc("POST /api/autostart", ed(func(w http.ResponseWriter, r *http.Request) {
		var body struct{ Enabled bool }
		_ = json.NewDecoder(r.Body).Decode(&body)
		if err := setAutostart(body.Enabled); err != nil {
			writeErr(w, 500, err.Error())
			return
		}
		writeJSON(w, 200, map[string]any{"autostart": autostartEnabled()})
	}))
	mux.HandleFunc("POST /api/restart", ed(func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, 200, map[string]any{"ok": true})
		go func() { time.Sleep(300 * time.Millisecond); a.restart() }()
	}))
	mux.HandleFunc("POST /api/browse", ed(func(w http.ResponseWriter, r *http.Request) {
		path, err := browseFile("Choose a program, shortcut or file")
		if err != nil {
			writeErr(w, 501, err.Error())
			return
		}
		writeJSON(w, 200, map[string]any{"path": path})
	}))
	mux.HandleFunc("POST /api/open-folder", ed(func(w http.ResponseWriter, r *http.Request) {
		_ = openURL(filepath.Dir(a.path))
		writeJSON(w, 200, map[string]any{"ok": true})
	}))
	return a.hostGuard(mux)
}

// hostGuard blocks DNS-rebinding: local requests must use a loopback Host header.
func (a *App) hostGuard(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if isLocal(r) && (strings.HasPrefix(r.URL.Path, "/editor") || strings.HasPrefix(r.URL.Path, "/api/")) {
			host := r.Host
			if h, _, err := net.SplitHostPort(r.Host); err == nil {
				host = h
			}
			if host != "127.0.0.1" && host != "localhost" && host != "::1" {
				writeErr(w, 403, "use http://127.0.0.1 to open the editor")
				return
			}
		}
		next.ServeHTTP(w, r)
	})
}

func (a *App) portal(h http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		a.refresh()
		if !a.tokenOK(r) {
			logf("rejected %s %s from %s (bad token)", r.Method, r.URL.Path, remoteIP(r))
			writeErr(w, 401, "bad token")
			return
		}
		h(w, r)
	}
}

func (a *App) tokenOK(r *http.Request) bool {
	token, _, _, _ := a.agentSettings()
	given := r.Header.Get("X-Deck-Token")
	return token != "" && subtle.ConstantTimeCompare([]byte(given), []byte(token)) == 1
}

func (a *App) editorKeyOK(r *http.Request, allowQuery bool) bool {
	k := r.Header.Get("X-Editor-Key")
	if k == "" && allowQuery {
		k = r.URL.Query().Get("k")
	}
	return k != "" && subtle.ConstantTimeCompare([]byte(k), []byte(a.editorKey)) == 1
}

func isLocal(r *http.Request) bool {
	ip := net.ParseIP(remoteIP(r))
	return ip != nil && ip.IsLoopback()
}

func remoteIP(r *http.Request) string {
	h, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return h
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}

func writeErr(w http.ResponseWriter, code int, msg string) {
	writeJSON(w, code, map[string]any{"error": msg})
}

func writeActionResult(w http.ResponseWriter, err error) {
	var br badRequestError
	switch {
	case err == nil:
		writeJSON(w, 200, map[string]any{"ok": true})
	case errors.Is(err, errShellDisabled):
		writeErr(w, 403, err.Error())
	case errors.As(err, &br):
		writeErr(w, 400, err.Error())
	default:
		writeErr(w, 500, err.Error())
	}
}

// ---------------------------------------------------------------- icons

var iconName = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9 ._()-]{0,80}\.(png|jpg|jpeg|gif|webp|bmp)$`)

func (a *App) serveIcon(w http.ResponseWriter, r *http.Request, name string) {
	if !iconName.MatchString(strings.ToLower(name)) || filepath.Base(name) != name {
		writeErr(w, 404, "no such icon")
		return
	}
	full := filepath.Join(a.iconsDir, name)
	if st, err := os.Stat(full); err != nil || st.IsDir() {
		writeErr(w, 404, "no such icon")
		return
	}
	w.Header().Set("Cache-Control", "max-age=60")
	http.ServeFile(w, r, full)
}

func (a *App) apiListIcons(w http.ResponseWriter, r *http.Request) {
	ents, _ := os.ReadDir(a.iconsDir)
	names := []string{}
	for _, e := range ents {
		if !e.IsDir() && iconName.MatchString(strings.ToLower(e.Name())) {
			names = append(names, e.Name())
		}
	}
	sort.Strings(names)
	writeJSON(w, 200, names)
}

func (a *App) apiUploadIcon(w http.ResponseWriter, r *http.Request) {
	name := filepath.Base(r.URL.Query().Get("name"))
	name = regexp.MustCompile(`[^A-Za-z0-9 ._()-]`).ReplaceAllString(name, "_")
	name = strings.TrimLeft(name, "._ -")
	if !iconName.MatchString(strings.ToLower(name)) {
		writeErr(w, 400, "icons must be .png, .jpg, .gif, .webp or .bmp")
		return
	}
	data, err := io.ReadAll(io.LimitReader(r.Body, 5<<20+1))
	if err != nil || len(data) == 0 {
		writeErr(w, 400, "empty upload")
		return
	}
	if len(data) > 5<<20 {
		writeErr(w, 400, "icon is larger than 5 MB")
		return
	}
	if err := os.WriteFile(filepath.Join(a.iconsDir, name), data, 0o644); err != nil {
		writeErr(w, 500, err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"name": name})
}

func (a *App) apiDeleteIcon(w http.ResponseWriter, r *http.Request) {
	name := r.PathValue("name")
	if !iconName.MatchString(strings.ToLower(name)) || filepath.Base(name) != name {
		writeErr(w, 400, "bad name")
		return
	}
	_ = os.Remove(filepath.Join(a.iconsDir, name))
	writeJSON(w, 200, map[string]any{"ok": true})
}

// ---------------------------------------------------------------- editor API

func (a *App) apiState(w http.ResponseWriter, r *http.Request) {
	a.refresh()
	_, cfgPort, _, _ := a.agentSettings()
	a.mu.RLock()
	version := a.version
	a.mu.RUnlock()
	writeJSON(w, 200, map[string]any{
		"config":      a.snapshot(),
		"version":     version,
		"configPath":  a.path,
		"iconsDir":    a.iconsDir,
		"addresses":   lanAddresses(),
		"port":        a.port,
		"needRestart": cfgPort != a.port,
		"autostart":   autostartEnabled(),
		"platform":    platformName,
		"build":       buildVersion,
		"hostname":    hostname(),
	})
}

func (a *App) apiSaveConfig(w http.ResponseWriter, r *http.Request) {
	var cfg map[string]any
	if err := json.NewDecoder(io.LimitReader(r.Body, 8<<20)).Decode(&cfg); err != nil {
		writeErr(w, 400, "bad JSON: "+err.Error())
		return
	}
	if err := a.save(cfg); err != nil {
		var br badRequestError
		code := 500
		if errors.As(err, &br) {
			code = 400
		}
		writeErr(w, code, err.Error())
		return
	}
	_, cfgPort, _, _ := a.agentSettings()
	a.mu.RLock()
	v := a.version
	a.mu.RUnlock()
	logf("layout saved from editor (version %s)", v)
	writeJSON(w, 200, map[string]any{"ok": true, "version": v, "needRestart": cfgPort != a.port})
}

type testBody struct {
	Action     map[string]any `json:"action"`
	HA         haSettings     `json:"homeassistant"`
	OBS        obsSettings    `json:"obs"`
	AllowShell bool           `json:"allow_shell"`
	PCs        []pcEntry      `json:"pcs"`
}

func (a *App) apiTest(w http.ResponseWriter, r *http.Request) {
	var b testBody
	if err := json.NewDecoder(io.LimitReader(r.Body, 1<<20)).Decode(&b); err != nil || b.Action == nil {
		writeErr(w, 400, "bad request")
		return
	}
	err := a.runAny(b, b.Action, 0)
	a.record("editor test", describeAction(b.Action), err)
	writeActionResult(w, err)
}

// runAny executes any action type from the PC (used by the editor's Test button).
func (a *App) runAny(b testBody, act map[string]any, depth int) error {
	if depth > 8 {
		return badRequest("macro nested too deep")
	}
	switch str(act["type"]) {
	case "pc":
		if id := str(act["pc"]); id != "" {
			pc, ok := findPC(b.PCs, id)
			if !ok {
				return badRequest("unknown PC '%s'", id)
			}
			return forwardPC(pc, act)
		}
		return runPC(act, b.AllowShell)
	case "ha":
		return b.HA.callService(str(act["service"]), obj(act["data"]))
	case "obs":
		_, err := b.OBS.run(obsReq{Type: str(act["request"]), Data: obj(act["data"])})
		return err
	case "delay":
		time.Sleep(time.Duration(min(num(act["ms"], 250), 60000)) * time.Millisecond)
		return nil
	case "page":
		return nil // navigation only happens on the tablet
	case "multi":
		for _, s := range anyList(act["steps"]) {
			if err := a.runAny(b, obj(s), depth+1); err != nil {
				return err
			}
		}
		return nil
	default:
		return badRequest("unknown action type '%s'", str(act["type"]))
	}
}

func (a *App) apiHAEntities(w http.ResponseWriter, r *http.Request) {
	var h haSettings
	_ = json.NewDecoder(r.Body).Decode(&h)
	ents, err := h.entities()
	if err != nil {
		writeErr(w, 502, err.Error())
		return
	}
	svcs, _ := h.services()
	writeJSON(w, 200, map[string]any{"entities": ents, "services": svcs})
}

func (a *App) apiOBSLists(w http.ResponseWriter, r *http.Request) {
	var o obsSettings
	_ = json.NewDecoder(r.Body).Decode(&o)
	scenes, inputs, err := o.lists()
	if err != nil {
		writeErr(w, 502, err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"scenes": scenes, "inputs": inputs})
}

// macAddresses lists MACs of interfaces that have a LAN IPv4 address (for Wake-on-LAN).
func macAddresses() []string {
	var out []string
	ifaces, _ := net.Interfaces()
	for _, ifc := range ifaces {
		if ifc.Flags&net.FlagUp == 0 || ifc.Flags&net.FlagLoopback != 0 || len(ifc.HardwareAddr) != 6 {
			continue
		}
		addrs, _ := ifc.Addrs()
		for _, ad := range addrs {
			if ipn, ok := ad.(*net.IPNet); ok && ipn.IP.To4() != nil && !ipn.IP.IsLinkLocalUnicast() {
				out = append(out, ifc.HardwareAddr.String())
				break
			}
		}
	}
	return out
}

func lanAddresses() []string {
	var out []string
	ifaces, _ := net.Interfaces()
	for _, ifc := range ifaces {
		if ifc.Flags&net.FlagUp == 0 || ifc.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, _ := ifc.Addrs()
		for _, ad := range addrs {
			if ipn, ok := ad.(*net.IPNet); ok {
				if ip4 := ipn.IP.To4(); ip4 != nil && !ip4.IsLinkLocalUnicast() {
					out = append(out, ip4.String())
				}
			}
		}
	}
	sort.Slice(out, func(i, j int) bool { return rankIP(out[i]) < rankIP(out[j]) })
	return out
}

func rankIP(s string) string {
	switch {
	case strings.HasPrefix(s, "192.168."):
		return "0" + s
	case strings.HasPrefix(s, "10."):
		return "1" + s
	case strings.HasPrefix(s, "172."):
		return "2" + s
	}
	return "3" + s
}

func (a *App) editorURL() string {
	return "http://127.0.0.1:" + strconv.Itoa(a.port) + "/editor/#k=" + a.editorKey
}
