//go:build windows

package main

import (
	"os"
	"os/exec"
	"path/filepath"
	"syscall"
	"unsafe"
)

var (
	procGetSystemTimes       = kernel32.NewProc("GetSystemTimes")
	procGlobalMemoryStatusEx = kernel32.NewProc("GlobalMemoryStatusEx")
	procGetDiskFreeSpaceExW  = kernel32.NewProc("GetDiskFreeSpaceExW")
	procGetTickCount64       = kernel32.NewProc("GetTickCount64")
	procLockWorkStation      = user32.NewProc("LockWorkStation")
	procPostMessageWStats    = user32.NewProc("PostMessageW")
	procSetSuspendState      = syscall.NewLazyDLL("powrprof.dll").NewProc("SetSuspendState")
)

func ft(f [2]uint32) uint64 { return uint64(f[1])<<32 | uint64(f[0]) }

func cpuTimes() (idle, total uint64, ok bool) {
	var i, k, u [2]uint32
	r, _, _ := procGetSystemTimes.Call(uintptr(unsafe.Pointer(&i)), uintptr(unsafe.Pointer(&k)), uintptr(unsafe.Pointer(&u)))
	if r == 0 {
		return 0, 0, false
	}
	return ft(i), ft(k) + ft(u), true // kernel time includes idle time
}

type memoryStatusEx struct {
	dwLength                uint32
	dwMemoryLoad            uint32
	ullTotalPhys            uint64
	ullAvailPhys            uint64
	ullTotalPageFile        uint64
	ullAvailPageFile        uint64
	ullTotalVirtual         uint64
	ullAvailVirtual         uint64
	ullAvailExtendedVirtual uint64
}

func memoryUsage() (used, total uint64, ok bool) {
	var m memoryStatusEx
	m.dwLength = uint32(unsafe.Sizeof(m))
	if r, _, _ := procGlobalMemoryStatusEx.Call(uintptr(unsafe.Pointer(&m))); r == 0 {
		return 0, 0, false
	}
	return m.ullTotalPhys - m.ullAvailPhys, m.ullTotalPhys, true
}

func diskUsage() (free, total uint64, ok bool) {
	drive := os.Getenv("SystemDrive")
	if drive == "" {
		drive = "C:"
	}
	var avail, tot, totFree uint64
	r, _, _ := procGetDiskFreeSpaceExW.Call(uintptr(unsafe.Pointer(u16(drive+`\`))),
		uintptr(unsafe.Pointer(&avail)), uintptr(unsafe.Pointer(&tot)), uintptr(unsafe.Pointer(&totFree)))
	if r == 0 {
		return 0, 0, false
	}
	return avail, tot, true
}

func uptimeSeconds() int64 {
	r, _, _ := procGetTickCount64.Call()
	return int64(r) / 1000
}

func nvidiaSmiPath() string {
	if p, err := exec.LookPath("nvidia-smi.exe"); err == nil {
		return p
	}
	return filepath.Join(os.Getenv("SystemRoot"), `System32\nvidia-smi.exe`)
}

func hideWindow(cmd *exec.Cmd) {
	cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
}

// powerAction: shutdown | restart | signout | sleep | hibernate | lock | monitor_off
func powerAction(op string) error {
	shutdown := func(args ...string) error {
		cmd := exec.Command(filepath.Join(os.Getenv("SystemRoot"), `System32\shutdown.exe`), args...)
		hideWindow(cmd)
		return cmd.Run()
	}
	switch op {
	case "shutdown":
		return shutdown("/s", "/t", "0")
	case "restart":
		return shutdown("/r", "/t", "0")
	case "signout":
		return shutdown("/l")
	case "lock":
		if r, _, e := procLockWorkStation.Call(); r == 0 {
			return e
		}
		return nil
	case "sleep", "hibernate":
		h := uintptr(0)
		if op == "hibernate" {
			h = 1
		}
		if r, _, e := procSetSuspendState.Call(h, 0, 0); r == 0 {
			return e
		}
		return nil
	case "monitor_off":
		// HWND_BROADCAST, WM_SYSCOMMAND, SC_MONITORPOWER, 2 = off
		procPostMessageWStats.Call(0xFFFF, 0x0112, 0xF170, 2)
		return nil
	}
	return badRequest("unknown power action '%s'", op)
}
