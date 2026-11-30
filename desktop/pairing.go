package main

// Pairing: a tablet finds the PC on the LAN (GET /ping), asks to pair (POST /pair/request),
// the user clicks Allow in the editor, and the tablet collects the token (GET /pair/status/{id}).
// No token typing on the tablet.

import (
	"crypto/rand"
	"encoding/json"
	"fmt"
	"io"
	"math/big"
	"net/http"
	"sort"
	"strings"
	"sync"
	"time"
)

type pairRequest struct {
	ID      string    `json:"id"`
	Code    string    `json:"code"`
	Device  string    `json:"device"`
	IP      string    `json:"ip"`
	Status  string    `json:"status"` // pending | approved | denied
	Created time.Time `json:"-"`
	Age     int       `json:"age"`
}

type pairing struct {
	mu         sync.Mutex
	reqs       map[string]*pairRequest
	lastEditor time.Time // last time an editor window polled for requests
}

const pairTTL = 3 * time.Minute

func (p *pairing) prune() {
	for id, r := range p.reqs {
		if time.Since(r.Created) > pairTTL {
			delete(p.reqs, id)
		}
	}
}

func (a *App) pairRoutes(mux *http.ServeMux) {
	p := &a.pair
	p.reqs = map[string]*pairRequest{}

	mux.HandleFunc("POST /pair/request", func(w http.ResponseWriter, r *http.Request) {
		var body struct{ Device string }
		_ = json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&body)
		dev := strings.TrimSpace(body.Device)
		if dev == "" {
			dev = "Tablet"
		}
		if len(dev) > 60 {
			dev = dev[:60]
		}
		p.mu.Lock()
		p.prune()
		pendingFromIP := 0
		for _, q := range p.reqs {
			if q.Status == "pending" {
				if q.IP == remoteIP(r) {
					pendingFromIP++
				}
			}
		}
		if len(p.reqs) >= 10 || pendingFromIP >= 2 {
			p.mu.Unlock()
			writeErr(w, 429, "too many pairing requests - wait a minute and try again")
			return
		}
		n, _ := rand.Int(rand.Reader, big.NewInt(9000))
		req := &pairRequest{ID: randomToken(18), Code: fmt.Sprintf("%04d", n.Int64()+1000), Device: dev,
			IP: remoteIP(r), Status: "pending", Created: time.Now()}
		p.reqs[req.ID] = req
		editorOpen := time.Since(p.lastEditor) < 8*time.Second
		p.mu.Unlock()

		logf("pairing request from %s (%s), code %s", req.Device, req.IP, req.Code)
		notifyPairing(req.Device, req.Code)
		if !editorOpen {
			go a.openEditor() // bring the Allow prompt up on the PC screen
		}
		writeJSON(w, 200, map[string]any{"id": req.ID, "code": req.Code, "expires_in": int(pairTTL.Seconds())})
	})

	mux.HandleFunc("GET /pair/status/{id}", func(w http.ResponseWriter, r *http.Request) {
		p.mu.Lock()
		p.prune()
		req, ok := p.reqs[r.PathValue("id")]
		var status string
		if ok {
			status = req.Status
			if status != "pending" {
				delete(p.reqs, req.ID) // one-shot
			}
		}
		p.mu.Unlock()
		if !ok {
			writeJSON(w, 200, map[string]any{"status": "expired"})
			return
		}
		out := map[string]any{"status": status}
		if status == "approved" {
			token, port, _, _ := a.agentSettings()
			out["token"], out["port"] = token, port
			a.record(req.IP, "paired "+req.Device, nil)
		}
		writeJSON(w, 200, out)
	})
}

func (a *App) pairEditorRoutes(mux *http.ServeMux, ed func(http.HandlerFunc) http.HandlerFunc) {
	p := &a.pair
	mux.HandleFunc("GET /api/pair", ed(func(w http.ResponseWriter, r *http.Request) {
		p.mu.Lock()
		p.lastEditor = time.Now()
		p.prune()
		list := []pairRequest{}
		for _, q := range p.reqs {
			if q.Status == "pending" {
				c := *q
				c.Age = int(time.Since(q.Created).Seconds())
				list = append(list, c)
			}
		}
		p.mu.Unlock()
		sort.Slice(list, func(i, j int) bool { return list[i].Age > list[j].Age })
		writeJSON(w, 200, list)
	}))
	mux.HandleFunc("POST /api/pair/{id}", ed(func(w http.ResponseWriter, r *http.Request) {
		var body struct{ Approve bool }
		_ = json.NewDecoder(r.Body).Decode(&body)
		p.mu.Lock()
		req, ok := p.reqs[r.PathValue("id")]
		if ok && req.Status == "pending" {
			if body.Approve {
				req.Status = "approved"
			} else {
				req.Status = "denied"
			}
		}
		p.mu.Unlock()
		if !ok {
			writeErr(w, 404, "that request expired - start pairing again on the tablet")
			return
		}
		logf("pairing %s for %s (%s)", req.Status, req.Device, req.IP)
		writeJSON(w, 200, map[string]any{"ok": true})
	}))
}
