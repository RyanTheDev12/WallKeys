package main

// Multi-PC: other PCs running WallKeys.exe are listed in config "pcs". A PC action with
// "pc": "<id>" runs on that PC. Tablets send those actions straight to the other PC; this PC
// relays them too (used by the editor's Test button and as a fallback).

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

type pcEntry struct {
	ID    string  `json:"id"`
	Name  string  `json:"name"`
	Host  string  `json:"host"`
	Port  float64 `json:"port"`
	Token string  `json:"token"`
}

func (p pcEntry) base() string {
	port := int(p.Port)
	if port == 0 {
		port = 8765
	}
	return "http://" + net.JoinHostPort(p.Host, strconv.Itoa(port))
}

func pcList(cfg map[string]any) []pcEntry {
	var out []pcEntry
	b, _ := json.Marshal(cfg["pcs"])
	_ = json.Unmarshal(b, &out)
	return out
}

func findPC(list []pcEntry, id string) (pcEntry, bool) {
	for _, p := range list {
		if p.ID == id {
			return p, true
		}
	}
	return pcEntry{}, false
}

var lanClient = &http.Client{Timeout: 6 * time.Second}

// forwardPC sends a pc action to another PC's agent.
func forwardPC(pc pcEntry, act map[string]any) error {
	body, _ := json.Marshal(act)
	req, _ := http.NewRequest("POST", pc.base()+"/action", bytes.NewReader(body))
	req.Header.Set("X-Deck-Token", pc.Token)
	req.Header.Set("Content-Type", "application/json")
	resp, err := lanClient.Do(req)
	if err != nil {
		return fmt.Errorf("can't reach %s (%s): %v", pc.Name, pc.Host, err)
	}
	defer resp.Body.Close()
	if resp.StatusCode == 200 {
		return nil
	}
	var e struct{ Error string }
	_ = json.NewDecoder(resp.Body).Decode(&e)
	if resp.StatusCode == 401 {
		return fmt.Errorf("%s rejected the token - re-link it in Settings → Other PCs", pc.Name)
	}
	if e.Error == "" {
		e.Error = resp.Status
	}
	return fmt.Errorf("%s: %s", pc.Name, e.Error)
}

type foundPC struct {
	Name    string `json:"name"`
	Host    string `json:"host"`
	Port    int    `json:"port"`
	Pairing bool   `json:"pairing"`
}

// scanLAN probes every address in this PC's /24 networks for a WallKeys agent.
func scanLAN(port int) []foundPC {
	own := map[string]bool{}
	var targets []string
	ifaces, _ := net.Interfaces()
	for _, ifc := range ifaces {
		if ifc.Flags&net.FlagUp == 0 || ifc.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, _ := ifc.Addrs()
		for _, ad := range addrs {
			ipn, ok := ad.(*net.IPNet)
			if !ok {
				continue
			}
			ip4 := ipn.IP.To4()
			if ip4 == nil || ip4.IsLinkLocalUnicast() {
				continue
			}
			own[ip4.String()] = true
			for i := 1; i < 255; i++ {
				targets = append(targets, fmt.Sprintf("%d.%d.%d.%d", ip4[0], ip4[1], ip4[2], i))
			}
		}
	}
	client := &http.Client{Timeout: 900 * time.Millisecond}
	var mu sync.Mutex
	var out []foundPC
	seen := map[string]bool{}
	sem := make(chan struct{}, 64)
	var wg sync.WaitGroup
	for _, ip := range targets {
		if own[ip] {
			continue
		}
		wg.Add(1)
		sem <- struct{}{}
		go func(ip string) {
			defer func() { <-sem; wg.Done() }()
			resp, err := client.Get("http://" + net.JoinHostPort(ip, strconv.Itoa(port)) + "/ping")
			if err != nil {
				return
			}
			defer resp.Body.Close()
			var p struct {
				OK      bool   `json:"ok"`
				App     string `json:"app"`
				Name    string `json:"name"`
				Pairing bool   `json:"pairing"`
			}
			if json.NewDecoder(io.LimitReader(resp.Body, 4096)).Decode(&p) != nil || !p.OK {
				return
			}
			mu.Lock()
			if !seen[ip] {
				seen[ip] = true
				name := p.Name
				if name == "" {
					name = ip
				}
				out = append(out, foundPC{name, ip, port, p.Pairing})
			}
			mu.Unlock()
		}(ip)
	}
	wg.Wait()
	sort.Slice(out, func(i, j int) bool { return out[i].Name < out[j].Name })
	return out
}

func (a *App) pcRoutes(mux *http.ServeMux, ed func(http.HandlerFunc) http.HandlerFunc) {
	type target struct {
		Host  string  `json:"host"`
		Port  float64 `json:"port"`
		Token string  `json:"token"`
		ID    string  `json:"id"`
	}
	readTarget := func(r *http.Request) (target, pcEntry, error) {
		var t target
		if err := json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&t); err != nil || strings.TrimSpace(t.Host) == "" {
			return t, pcEntry{}, badRequest("host is required")
		}
		return t, pcEntry{Host: strings.TrimSpace(t.Host), Port: t.Port, Token: t.Token, Name: t.Host}, nil
	}

	mux.HandleFunc("POST /api/pcs/scan", ed(func(w http.ResponseWriter, r *http.Request) {
		var body struct{ Port int }
		_ = json.NewDecoder(r.Body).Decode(&body)
		if body.Port == 0 {
			body.Port = 8765
		}
		writeJSON(w, 200, scanLAN(body.Port))
	}))

	// Ask another PC to pair with this one (the user clicks Allow on that PC).
	mux.HandleFunc("POST /api/pcs/pair", ed(func(w http.ResponseWriter, r *http.Request) {
		_, pc, err := readTarget(r)
		if err != nil {
			writeErr(w, 400, err.Error())
			return
		}
		host, _ := os.Hostname()
		body, _ := json.Marshal(map[string]any{"device": host + " (WallKeys)"})
		resp, err := lanClient.Post(pc.base()+"/pair/request", "application/json", bytes.NewReader(body))
		if err != nil {
			writeErr(w, 502, "can't reach "+pc.Host+": "+err.Error())
			return
		}
		defer resp.Body.Close()
		data, _ := io.ReadAll(io.LimitReader(resp.Body, 8192))
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(resp.StatusCode)
		_, _ = w.Write(data)
	}))

	mux.HandleFunc("POST /api/pcs/pair-status", ed(func(w http.ResponseWriter, r *http.Request) {
		t, pc, err := readTarget(r)
		if err != nil || t.ID == "" {
			writeErr(w, 400, "host and id are required")
			return
		}
		resp, err := lanClient.Get(pc.base() + "/pair/status/" + t.ID)
		if err != nil {
			writeErr(w, 502, "can't reach "+pc.Host+": "+err.Error())
			return
		}
		defer resp.Body.Close()
		data, _ := io.ReadAll(io.LimitReader(resp.Body, 8192))
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(resp.StatusCode)
		_, _ = w.Write(data)
	}))

	// Check a linked PC: reachable, token accepted, and its name.
	mux.HandleFunc("POST /api/pcs/check", ed(func(w http.ResponseWriter, r *http.Request) {
		_, pc, err := readTarget(r)
		if err != nil {
			writeErr(w, 400, err.Error())
			return
		}
		client := &http.Client{Timeout: 2500 * time.Millisecond}
		resp, err := client.Get(pc.base() + "/ping")
		if err != nil {
			writeJSON(w, 200, map[string]any{"ok": false, "error": "offline or unreachable"})
			return
		}
		var p struct{ Name string }
		_ = json.NewDecoder(io.LimitReader(resp.Body, 4096)).Decode(&p)
		resp.Body.Close()
		req, _ := http.NewRequest("GET", pc.base()+"/version", nil)
		req.Header.Set("X-Deck-Token", pc.Token)
		resp2, err := client.Do(req)
		if err != nil {
			writeJSON(w, 200, map[string]any{"ok": false, "name": p.Name, "error": err.Error()})
			return
		}
		resp2.Body.Close()
		if resp2.StatusCode == 401 {
			writeJSON(w, 200, map[string]any{"ok": false, "name": p.Name, "error": "token rejected – re-link"})
			return
		}
		writeJSON(w, 200, map[string]any{"ok": resp2.StatusCode == 200, "name": p.Name})
	}))
}
