package main

import (
	"embed"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"time"
)

//go:embed web defaults assets
var assets embed.FS

var buildVersion = "2.0"

var (
	logger  *log.Logger
	onExit  []func()
	theApp  *App
	options struct {
		config    string
		autostart bool
		noOpen    bool
		editorKey string
		headless  bool
	}
)

func init() {
	// The Win32 tray message loop must stay on the main OS thread.
	runtime.LockOSThread()
}

func logf(f string, a ...any) {
	if logger != nil {
		logger.Printf(f, a...)
	}
}

func dataDir() string {
	if d, err := os.UserConfigDir(); err == nil { // %APPDATA% on Windows
		return filepath.Join(d, "WallKeys")
	}
	return "."
}

// configPath: --config flag > config.json next to the exe (portable mode) > %APPDATA%\WallKeys\config.json
func configPath() string {
	if options.config != "" {
		p, _ := filepath.Abs(options.config)
		return p
	}
	if exe, err := os.Executable(); err == nil {
		p := filepath.Join(filepath.Dir(exe), "config.json")
		if _, err := os.Stat(p); err == nil {
			return p
		}
	}
	return filepath.Join(dataDir(), "config.json")
}

func setupLog() {
	_ = os.MkdirAll(dataDir(), 0o755)
	p := filepath.Join(dataDir(), "wallkeys.log")
	if st, err := os.Stat(p); err == nil && st.Size() > 1<<20 {
		_ = os.Rename(p, p+".old")
	}
	var w io.Writer = os.Stderr
	if f, err := os.OpenFile(p, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644); err == nil {
		if options.headless {
			w = io.MultiWriter(f, os.Stderr)
		} else {
			w = f
		}
	}
	logger = log.New(w, "", log.LstdFlags)
}

func fatal(msg string) {
	logf("FATAL: %s", msg)
	messageBox("WallKeys", msg, true)
	os.Exit(1)
}

func main() {
	flag.StringVar(&options.config, "config", "", "path to config.json")
	flag.BoolVar(&options.autostart, "autostart", false, "started at Windows logon (don't open the editor)")
	flag.BoolVar(&options.noOpen, "no-open", false, "don't open the editor on start")
	flag.StringVar(&options.editorKey, "editor-key", "", "reuse an editor session key (used by restart)")
	flag.BoolVar(&options.headless, "headless", false, "no tray icon; log to the console")
	flag.Parse()
	setupLog()
	logf("WallKeys %s starting (%s)", buildVersion, platformName)

	if !acquireSingleInstance() {
		// Already running: ask it to show its editor and quit.
		port := 8765
		if a, _, err := newApp(configPath()); err == nil {
			_, port, _, _ = a.agentSettings()
		}
		{
			req, _ := http.NewRequest("POST", "http://127.0.0.1:"+strconv.Itoa(port)+"/local/open-editor", nil)
			req.Header.Set("X-WallKeys-Local", "1")
			if resp, err := (&http.Client{Timeout: 2 * time.Second}).Do(req); err == nil {
				resp.Body.Close()
				return
			}
		}
		messageBox("WallKeys", "WallKeys is already running - look for its icon in the system tray.", false)
		return
	}

	migrateLegacy()
	startStatsSampler()
	app, created, err := newApp(configPath())
	if err != nil {
		fatal("Couldn't load the layout file:\n" + err.Error())
	}
	theApp = app
	app.editorKey = options.editorKey
	if app.editorKey == "" {
		app.editorKey = randomToken(18)
	}

	_, port, bind, _ := app.agentSettings()
	ln, err := net.Listen("tcp", net.JoinHostPort(bind, strconv.Itoa(port)))
	if err != nil {
		fatal(fmt.Sprintf("Can't listen on port %d - is another program using it?\n\n%v\n\n"+
			"Change agent.port in:\n%s", port, err, app.path))
	}
	app.port = port
	srv := &http.Server{Handler: app.routes(), ReadHeaderTimeout: 10 * time.Second}
	go func() {
		if err := srv.Serve(ln); err != nil && err != http.ErrServerClosed {
			fatal("Server stopped: " + err.Error())
		}
	}()
	logf("listening on %s:%d, config %s", bind, port, app.path)

	if !options.autostart && !options.noOpen && !options.headless {
		go func() { time.Sleep(300 * time.Millisecond); app.openEditor() }()
	}
	if options.headless {
		fmt.Printf("WallKeys running on :%d\nEditor: %s\n", port, app.editorURL())
		select {}
	}
	runTray(app, created)
	exit(0)
}

// migrateLegacy carries settings over from the app's earlier name ("Portal Deck").
func migrateLegacy() {
	newCfg := filepath.Join(dataDir(), "config.json")
	if options.config != "" {
		return
	}
	if _, err := os.Stat(newCfg); err == nil {
		return
	}
	oldDir := filepath.Join(filepath.Dir(dataDir()), "PortalDeck")
	data, err := os.ReadFile(filepath.Join(oldDir, "config.json"))
	if err != nil {
		return
	}
	_ = os.MkdirAll(filepath.Join(dataDir(), "icons"), 0o755)
	if os.WriteFile(newCfg, data, 0o644) == nil {
		logf("migrated layout from %s", oldDir)
	}
	if ents, err := os.ReadDir(filepath.Join(oldDir, "icons")); err == nil {
		for _, e := range ents {
			if b, err := os.ReadFile(filepath.Join(oldDir, "icons", e.Name())); err == nil {
				_ = os.WriteFile(filepath.Join(dataDir(), "icons", e.Name()), b, 0o644)
			}
		}
	}
	migrateLegacyAutostart()
}

func exit(code int) {
	for _, f := range onExit {
		f()
	}
	os.Exit(code)
}

func (a *App) openEditor() {
	if err := openAppWindow(a.editorURL()); err != nil {
		logf("open editor: %v", err)
	}
}

// restart relaunches the exe (e.g. after changing the port) keeping the editor session.
func (a *App) restart() {
	exe, err := os.Executable()
	if err != nil {
		logf("restart: %v", err)
		return
	}
	args := []string{"--no-open", "--editor-key", a.editorKey}
	if options.config != "" {
		args = append(args, "--config", options.config)
	}
	if options.headless {
		args = append(args, "--headless")
	}
	for _, f := range onExit {
		f()
	}
	onExit = nil
	releaseSingleInstance()
	cmd := exec.Command(exe, args...)
	if err := cmd.Start(); err != nil {
		logf("restart failed: %v", err)
	}
	os.Exit(0)
}
