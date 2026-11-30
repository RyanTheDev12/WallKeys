package main

import (
	"errors"
	"fmt"
	"os"
	"regexp"
	"time"
)

type badRequestError struct{ msg string }

func (e badRequestError) Error() string { return e.msg }

func badRequest(f string, a ...any) error { return badRequestError{fmt.Sprintf(f, a...)} }

var errShellDisabled = errors.New("shell actions are disabled (turn on \"Allow shell commands\" in Settings)")

func str(v any) string {
	s, _ := v.(string)
	return s
}

func num(v any, def float64) float64 {
	if f, ok := v.(float64); ok {
		return f
	}
	return def
}

func obj(v any) map[string]any {
	m, _ := v.(map[string]any)
	return m
}

var winEnv = regexp.MustCompile(`%([A-Za-z0-9_()]+)%`)

// expandEnv expands %VAR% (Windows style) and $VAR / ${VAR}.
func expandEnv(s string) string {
	s = winEnv.ReplaceAllStringFunc(s, func(m string) string {
		if v, ok := os.LookupEnv(m[1 : len(m)-1]); ok {
			return v
		}
		return m
	})
	return os.ExpandEnv(s)
}

// runPC executes one "pc" action on this computer.
func runPC(a map[string]any, allowShell bool) error {
	switch str(a["action"]) {
	case "hotkey":
		keys, err := parseKeys(str(a["keys"]))
		if err != nil {
			return err
		}
		return pressKeys(keys, time.Duration(num(a["hold_ms"], 0))*time.Millisecond)
	case "text":
		return typeText(str(a["text"]))
	case "launch":
		path := expandEnv(str(a["path"]))
		if path == "" {
			return badRequest("launch: no path")
		}
		var args []string
		if list, ok := a["args"].([]any); ok {
			for _, x := range list {
				args = append(args, expandEnv(fmt.Sprint(x)))
			}
		}
		return launch(path, args, expandEnv(str(a["cwd"])))
	case "url":
		u := str(a["url"])
		if u == "" {
			return badRequest("url: no url")
		}
		return openURL(u)
	case "power":
		op := str(a["op"])
		if op == "" {
			return badRequest("power: no op")
		}
		if op == "lock" || op == "monitor_off" {
			return powerAction(op)
		}
		// Reply to the tablet first, then power off / sleep.
		go func() { time.Sleep(700 * time.Millisecond); logf("power: %s", op); _ = powerAction(op) }()
		return nil
	case "shell":
		if !allowShell {
			return errShellDisabled
		}
		cmd := str(a["command"])
		if cmd == "" {
			return badRequest("shell: no command")
		}
		show, _ := a["show_window"].(bool)
		return runShell(cmd, expandEnv(str(a["cwd"])), show)
	default:
		return badRequest("unknown pc action '%s'", str(a["action"]))
	}
}

func hostname() string {
	h, _ := os.Hostname()
	return h
}

func describeAction(a map[string]any) string {
	if pc := str(a["pc"]); pc != "" && str(a["type"]) == "pc" {
		b := map[string]any{}
		for k, v := range a {
			if k != "pc" {
				b[k] = v
			}
		}
		return describeAction(b) + " → " + pc
	}
	switch str(a["type"]) {
	case "ha":
		return "HA " + str(a["service"])
	case "obs":
		return "OBS " + str(a["request"])
	case "multi":
		return "macro"
	}
	switch k := str(a["action"]); k {
	case "hotkey":
		return "hotkey " + str(a["keys"])
	case "text":
		return fmt.Sprintf("type %d chars", len([]rune(str(a["text"]))))
	case "launch":
		return "launch " + str(a["path"])
	case "url":
		return "open " + str(a["url"])
	case "shell":
		return "shell " + str(a["command"])
	case "power":
		return "power " + str(a["op"])
	default:
		return k
	}
}
