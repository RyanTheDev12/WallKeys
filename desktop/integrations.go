package main

// Home Assistant + OBS clients used by the editor (entity/scene pickers and the Test button).
// The tablet talks to HA and OBS directly; these are only for the PC-side editor.

import (
	"bufio"
	"bytes"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"sort"
	"strings"
	"time"
)

var httpClient = &http.Client{Timeout: 6 * time.Second}

type haSettings struct {
	URL   string `json:"url"`
	Token string `json:"token"`
}

func (h haSettings) do(method, path string, body any) ([]byte, error) {
	if h.URL == "" || h.Token == "" {
		return nil, badRequest("Home Assistant URL and token are not set")
	}
	var rd io.Reader
	if body != nil {
		b, _ := json.Marshal(body)
		rd = bytes.NewReader(b)
	}
	req, err := http.NewRequest(method, strings.TrimRight(h.URL, "/")+path, rd)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Authorization", "Bearer "+h.Token)
	req.Header.Set("Content-Type", "application/json")
	resp, err := httpClient.Do(req)
	if err != nil {
		return nil, fmt.Errorf("can't reach Home Assistant: %v", err)
	}
	defer resp.Body.Close()
	data, _ := io.ReadAll(io.LimitReader(resp.Body, 16<<20))
	if resp.StatusCode == 401 {
		return nil, errors.New("Home Assistant rejected the token (401)")
	}
	if resp.StatusCode >= 300 {
		return nil, fmt.Errorf("Home Assistant HTTP %d: %s", resp.StatusCode, truncate(string(data), 120))
	}
	return data, nil
}

func (h haSettings) callService(service string, data map[string]any) error {
	dot := strings.Index(service, ".")
	if dot <= 0 || dot == len(service)-1 {
		return badRequest("HA service must look like domain.service")
	}
	if data == nil {
		data = map[string]any{}
	}
	_, err := h.do("POST", "/api/services/"+service[:dot]+"/"+service[dot+1:], data)
	return err
}

type haEntity struct {
	ID    string `json:"entity_id"`
	Name  string `json:"name"`
	State string `json:"state"`
}

func (h haSettings) entities() ([]haEntity, error) {
	data, err := h.do("GET", "/api/states", nil)
	if err != nil {
		return nil, err
	}
	var raw []struct {
		ID    string         `json:"entity_id"`
		State string         `json:"state"`
		Attr  map[string]any `json:"attributes"`
	}
	if err := json.Unmarshal(data, &raw); err != nil {
		return nil, err
	}
	out := make([]haEntity, 0, len(raw))
	for _, r := range raw {
		out = append(out, haEntity{r.ID, str(r.Attr["friendly_name"]), r.State})
	}
	sort.Slice(out, func(i, j int) bool { return out[i].ID < out[j].ID })
	return out, nil
}

func (h haSettings) services() ([]string, error) {
	data, err := h.do("GET", "/api/services", nil)
	if err != nil {
		return nil, err
	}
	var raw []struct {
		Domain   string                     `json:"domain"`
		Services map[string]json.RawMessage `json:"services"`
	}
	if err := json.Unmarshal(data, &raw); err != nil {
		return nil, err
	}
	var out []string
	for _, d := range raw {
		for s := range d.Services {
			out = append(out, d.Domain+"."+s)
		}
	}
	sort.Strings(out)
	return out, nil
}

// ---------------------------------------------------------------- OBS WebSocket v5

type obsSettings struct {
	Host     string  `json:"host"`
	Port     float64 `json:"port"`
	Password string  `json:"password"`
}

type obsReq struct {
	Type string
	Data map[string]any
}

// obsSession opens a connection, runs the requests in order and returns each responseData.
func (o obsSettings) run(reqs ...obsReq) ([]map[string]any, error) {
	if o.Host == "" {
		return nil, badRequest("OBS host is not set")
	}
	port := int(o.Port)
	if port == 0 {
		port = 4455
	}
	ws, err := wsDial(net.JoinHostPort(o.Host, fmt.Sprint(port)), 4*time.Second)
	if err != nil {
		return nil, fmt.Errorf("can't reach OBS: %v", err)
	}
	defer ws.close()

	hello, err := ws.readJSON()
	if err != nil {
		return nil, err
	}
	ident := map[string]any{"rpcVersion": 1, "eventSubscriptions": 0}
	if auth := obj(obj(hello["d"])["authentication"]); auth != nil {
		if o.Password == "" {
			return nil, errors.New("OBS requires a password")
		}
		secret := sha256b64(o.Password + str(auth["salt"]))
		ident["authentication"] = sha256b64(secret + str(auth["challenge"]))
	}
	if err := ws.writeJSON(map[string]any{"op": 1, "d": ident}); err != nil {
		return nil, err
	}
	if m, err := ws.readJSON(); err != nil {
		return nil, err
	} else if num(m["op"], -1) != 2 {
		return nil, errors.New("OBS did not accept identify")
	}

	var out []map[string]any
	for i, r := range reqs {
		id := fmt.Sprintf("ed-%d", i)
		d := map[string]any{"requestType": r.Type, "requestId": id}
		if r.Data != nil {
			d["requestData"] = r.Data
		}
		if err := ws.writeJSON(map[string]any{"op": 6, "d": d}); err != nil {
			return nil, err
		}
		for {
			m, err := ws.readJSON()
			if err != nil {
				return nil, err
			}
			rd := obj(m["d"])
			if num(m["op"], -1) != 7 || str(rd["requestId"]) != id {
				continue
			}
			st := obj(rd["requestStatus"])
			if ok, _ := st["result"].(bool); !ok {
				c := str(st["comment"])
				if c == "" {
					c = fmt.Sprintf("error %v", st["code"])
				}
				return nil, fmt.Errorf("OBS %s: %s", r.Type, c)
			}
			out = append(out, obj(rd["responseData"]))
			break
		}
	}
	return out, nil
}

func (o obsSettings) lists() (scenes, inputs []string, err error) {
	res, err := o.run(obsReq{Type: "GetSceneList"}, obsReq{Type: "GetInputList"})
	if err != nil {
		return nil, nil, err
	}
	for _, s := range anyList(res[0]["scenes"]) {
		scenes = append(scenes, str(obj(s)["sceneName"]))
	}
	// OBS lists scenes bottom-up; show them top-down like the OBS UI.
	for i, j := 0, len(scenes)-1; i < j; i, j = i+1, j-1 {
		scenes[i], scenes[j] = scenes[j], scenes[i]
	}
	for _, s := range anyList(res[1]["inputs"]) {
		inputs = append(inputs, str(obj(s)["inputName"]))
	}
	return scenes, inputs, nil
}

func anyList(v any) []any { l, _ := v.([]any); return l }

func sha256b64(s string) string {
	h := sha256.Sum256([]byte(s))
	return base64.StdEncoding.EncodeToString(h[:])
}

func truncate(s string, n int) string {
	s = strings.TrimSpace(s)
	if len(s) > n {
		return s[:n] + "…"
	}
	return s
}

// ---------------------------------------------------------------- tiny WebSocket client (text frames)

type wsConn struct {
	c  net.Conn
	br *bufio.Reader
}

func wsDial(addr string, timeout time.Duration) (*wsConn, error) {
	c, err := net.DialTimeout("tcp", addr, timeout)
	if err != nil {
		return nil, err
	}
	_ = c.SetDeadline(time.Now().Add(3 * timeout))
	k := make([]byte, 16)
	_, _ = rand.Read(k)
	fmt.Fprintf(c, "GET / HTTP/1.1\r\nHost: %s\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"+
		"Sec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Protocol: obswebsocket.json\r\n\r\n",
		addr, base64.StdEncoding.EncodeToString(k))
	br := bufio.NewReader(c)
	resp, err := http.ReadResponse(br, nil)
	if err != nil {
		c.Close()
		return nil, err
	}
	if resp.StatusCode != 101 {
		c.Close()
		return nil, fmt.Errorf("websocket upgrade failed (HTTP %d)", resp.StatusCode)
	}
	return &wsConn{c, br}, nil
}

func (w *wsConn) close() {
	_ = w.writeFrame(0x8, []byte{0x03, 0xE8})
	w.c.Close()
}

func (w *wsConn) writeFrame(op byte, p []byte) error {
	hdr := []byte{0x80 | op}
	n := len(p)
	switch {
	case n < 126:
		hdr = append(hdr, 0x80|byte(n))
	case n < 65536:
		hdr = append(hdr, 0x80|126, byte(n>>8), byte(n))
	default:
		hdr = append(hdr, 0x80|127)
		hdr = binary.BigEndian.AppendUint64(hdr, uint64(n))
	}
	mask := make([]byte, 4)
	_, _ = rand.Read(mask)
	hdr = append(hdr, mask...)
	body := make([]byte, n)
	for i := range p {
		body[i] = p[i] ^ mask[i%4]
	}
	_, err := w.c.Write(append(hdr, body...))
	return err
}

func (w *wsConn) writeJSON(v any) error {
	b, _ := json.Marshal(v)
	return w.writeFrame(0x1, b)
}

func (w *wsConn) readMessage() ([]byte, error) {
	var msg []byte
	for {
		h := make([]byte, 2)
		if _, err := io.ReadFull(w.br, h); err != nil {
			return nil, err
		}
		fin, op := h[0]&0x80 != 0, h[0]&0x0f
		masked, n := h[1]&0x80 != 0, uint64(h[1]&0x7f)
		switch n {
		case 126:
			b := make([]byte, 2)
			if _, err := io.ReadFull(w.br, b); err != nil {
				return nil, err
			}
			n = uint64(binary.BigEndian.Uint16(b))
		case 127:
			b := make([]byte, 8)
			if _, err := io.ReadFull(w.br, b); err != nil {
				return nil, err
			}
			n = binary.BigEndian.Uint64(b)
		}
		if n > 32<<20 {
			return nil, errors.New("websocket frame too large")
		}
		var mask []byte
		if masked {
			mask = make([]byte, 4)
			if _, err := io.ReadFull(w.br, mask); err != nil {
				return nil, err
			}
		}
		p := make([]byte, n)
		if _, err := io.ReadFull(w.br, p); err != nil {
			return nil, err
		}
		if masked {
			for i := range p {
				p[i] ^= mask[i%4]
			}
		}
		switch op {
		case 0x8:
			code := 0
			if len(p) >= 2 {
				code = int(binary.BigEndian.Uint16(p))
			}
			if code == 4009 {
				return nil, errors.New("OBS password is wrong")
			}
			return nil, fmt.Errorf("OBS closed the connection (%d %s)", code, string(p[min(2, len(p)):]))
		case 0x9:
			_ = w.writeFrame(0xA, p)
			continue
		case 0xA:
			continue
		}
		msg = append(msg, p...)
		if fin {
			return msg, nil
		}
	}
}

func (w *wsConn) readJSON() (map[string]any, error) {
	b, err := w.readMessage()
	if err != nil {
		return nil, err
	}
	var m map[string]any
	return m, json.Unmarshal(b, &m)
}
