package main

// System stats for live tiles (GET /stats). CPU is sampled in the background; GPU comes from
// nvidia-smi when present.

import (
	"context"
	"os/exec"
	"strconv"
	"strings"
	"sync"
	"time"
)

var (
	cpuMu      sync.Mutex
	cpuPercent float64
	gpuMu      sync.Mutex
	gpuCache   map[string]any
	gpuAt      time.Time
)

func startStatsSampler() {
	go func() {
		prevIdle, prevTotal, ok := cpuTimes()
		for {
			time.Sleep(time.Second)
			idle, total, ok2 := cpuTimes()
			if ok && ok2 && total > prevTotal {
				p := 100 * (1 - float64(idle-prevIdle)/float64(total-prevTotal))
				if p < 0 {
					p = 0
				}
				cpuMu.Lock()
				cpuPercent = p
				cpuMu.Unlock()
			}
			prevIdle, prevTotal, ok = idle, total, ok2
		}
	}()
}

func systemStats() map[string]any {
	cpuMu.Lock()
	cpu := cpuPercent
	cpuMu.Unlock()
	out := map[string]any{"cpu": round1(cpu), "hostname": hostname(), "uptime": uptimeSeconds()}
	if used, total, ok := memoryUsage(); ok && total > 0 {
		out["ram"] = map[string]any{"used": used, "total": total, "pct": round1(100 * float64(used) / float64(total))}
	}
	if free, total, ok := diskUsage(); ok && total > 0 {
		out["disk"] = map[string]any{"free": free, "total": total, "pct": round1(100 * float64(total-free) / float64(total))}
	}
	if g := gpuStats(); g != nil {
		out["gpu"] = g
	}
	return out
}

func round1(f float64) float64 { return float64(int(f*10+0.5)) / 10 }

// gpuStats queries nvidia-smi (NVIDIA only), cached for 2 seconds.
func gpuStats() map[string]any {
	gpuMu.Lock()
	defer gpuMu.Unlock()
	if time.Since(gpuAt) < 2*time.Second {
		return gpuCache
	}
	gpuAt = time.Now()
	ctx, cancel := context.WithTimeout(context.Background(), 1500*time.Millisecond)
	defer cancel()
	cmd := exec.CommandContext(ctx, nvidiaSmiPath(), "--query-gpu=utilization.gpu,temperature.gpu,memory.used,memory.total,name",
		"--format=csv,noheader,nounits")
	hideWindow(cmd)
	b, err := cmd.Output()
	if err != nil {
		gpuCache = nil
		return nil
	}
	f := strings.Split(strings.Split(strings.TrimSpace(string(b)), "\n")[0], ",")
	if len(f) < 5 {
		gpuCache = nil
		return nil
	}
	num := func(s string) float64 { v, _ := strconv.ParseFloat(strings.TrimSpace(s), 64); return v }
	gpuCache = map[string]any{"pct": num(f[0]), "temp": num(f[1]), "mem_used": num(f[2]), "mem_total": num(f[3]), "name": strings.TrimSpace(f[4])}
	return gpuCache
}
