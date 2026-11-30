//go:build windows

package main

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"
	"time"
	"unicode/utf16"
	"unsafe"
)

const platformName = "windows"

var (
	user32   = syscall.NewLazyDLL("user32.dll")
	kernel32 = syscall.NewLazyDLL("kernel32.dll")
	shell32  = syscall.NewLazyDLL("shell32.dll")
	advapi32 = syscall.NewLazyDLL("advapi32.dll")

	procSendInput       = user32.NewProc("SendInput")
	procMapVirtualKeyW  = user32.NewProc("MapVirtualKeyW")
	procMessageBoxW     = user32.NewProc("MessageBoxW")
	procShellExecuteW   = shell32.NewProc("ShellExecuteW")
	procCreateMutexW    = kernel32.NewProc("CreateMutexW")
	procCloseHandle     = kernel32.NewProc("CloseHandle")
	procRegOpenKeyExW   = advapi32.NewProc("RegOpenKeyExW")
	procRegSetValueExW  = advapi32.NewProc("RegSetValueExW")
	procRegQueryValueEx = advapi32.NewProc("RegQueryValueExW")
	procRegDeleteValueW = advapi32.NewProc("RegDeleteValueW")
	procRegCloseKey     = advapi32.NewProc("RegCloseKey")
)

func u16(s string) *uint16 {
	p, _ := syscall.UTF16PtrFromString(s)
	return p
}

func u16OrNil(s string) uintptr {
	if s == "" {
		return 0
	}
	return uintptr(unsafe.Pointer(u16(s)))
}

// ---------------------------------------------------------------- keyboard

// INPUT with the KEYBDINPUT union member, laid out for 64-bit Windows (40 bytes).
type keyInput struct {
	typ     uint32
	_       uint32
	wVk     uint16
	wScan   uint16
	dwFlags uint32
	time    uint32
	_       uint32
	extra   uintptr
	_       [8]byte
}

const (
	keyeventfExtended = 0x0001
	keyeventfKeyUp    = 0x0002
	keyeventfUnicode  = 0x0004
)

func vkEvent(vk uint16, up bool) keyInput {
	var flags uint32
	if up {
		flags |= keyeventfKeyUp
	}
	if isExtendedKey(vk) {
		flags |= keyeventfExtended
	}
	scan, _, _ := procMapVirtualKeyW.Call(uintptr(vk), 0)
	return keyInput{typ: 1, wVk: vk, wScan: uint16(scan & 0xFF), dwFlags: flags}
}

func sendInputs(in []keyInput) error {
	if len(in) == 0 {
		return nil
	}
	n, _, e := procSendInput.Call(uintptr(len(in)), uintptr(unsafe.Pointer(&in[0])), unsafe.Sizeof(in[0]))
	if int(n) != len(in) {
		return fmt.Errorf("Windows blocked the keystrokes (%v). If the focused window runs as admin, "+
			"run WallKeys as admin too", e)
	}
	return nil
}

func pressKeys(keys []uint16, hold time.Duration) error {
	down := make([]keyInput, 0, len(keys))
	for _, k := range keys {
		down = append(down, vkEvent(k, false))
	}
	if err := sendInputs(down); err != nil {
		return err
	}
	if hold > 0 {
		time.Sleep(min(hold, 5*time.Second))
	}
	up := make([]keyInput, 0, len(keys))
	for i := len(keys) - 1; i >= 0; i-- {
		up = append(up, vkEvent(keys[i], true))
	}
	return sendInputs(up)
}

func typeText(text string) error {
	var in []keyInput
	for _, r := range strings.ReplaceAll(text, "\r", "") {
		if r == '\n' {
			in = append(in, vkEvent(0x0D, false), vkEvent(0x0D, true))
			continue
		}
		for _, unit := range utf16.Encode([]rune{r}) {
			in = append(in,
				keyInput{typ: 1, wScan: unit, dwFlags: keyeventfUnicode},
				keyInput{typ: 1, wScan: unit, dwFlags: keyeventfUnicode | keyeventfKeyUp})
		}
	}
	return sendInputs(in)
}

// ---------------------------------------------------------------- launching

func shellExecute(target, params, cwd string) error {
	r, _, _ := procShellExecuteW.Call(0, uintptr(unsafe.Pointer(u16("open"))),
		uintptr(unsafe.Pointer(u16(target))), u16OrNil(params), u16OrNil(cwd), 1 /* SW_SHOWNORMAL */)
	if r > 32 {
		return nil
	}
	switch r {
	case 2:
		return fmt.Errorf("file not found: %s", target)
	case 3:
		return fmt.Errorf("path not found: %s", target)
	case 5:
		return fmt.Errorf("access denied: %s", target)
	case 31:
		return fmt.Errorf("no app is associated with %s", target)
	}
	return fmt.Errorf("couldn't open %s (error %d)", target, r)
}

func launch(path string, args []string, cwd string) error {
	quoted := make([]string, len(args))
	for i, a := range args {
		quoted[i] = syscall.EscapeArg(a)
	}
	if cwd == "" && filepath.IsAbs(path) {
		cwd = filepath.Dir(path)
	}
	return shellExecute(path, strings.Join(quoted, " "), cwd)
}

func openURL(u string) error { return shellExecute(u, "", "") }

func runShell(command, cwd string, show bool) error {
	cmd := exec.Command("cmd.exe")
	cmd.SysProcAttr = &syscall.SysProcAttr{CmdLine: "/C " + command}
	if show {
		cmd.SysProcAttr.CreationFlags = 0x00000010 // CREATE_NEW_CONSOLE
	} else {
		cmd.SysProcAttr.HideWindow = true
		cmd.SysProcAttr.CreationFlags = 0x08000000 // CREATE_NO_WINDOW
	}
	cmd.Dir = cwd
	if err := cmd.Start(); err != nil {
		return err
	}
	go func() { _ = cmd.Wait() }()
	return nil
}

// openAppWindow opens the editor as a chromeless app window (Edge/Chrome --app), else the default browser.
func openAppWindow(url string) error {
	var candidates []string
	for _, env := range []string{"ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA"} {
		base := os.Getenv(env)
		if base == "" {
			continue
		}
		candidates = append(candidates,
			filepath.Join(base, `Microsoft\Edge\Application\msedge.exe`),
			filepath.Join(base, `Google\Chrome\Application\chrome.exe`))
	}
	for _, exe := range candidates {
		if _, err := os.Stat(exe); err == nil {
			cmd := exec.Command(exe, "--app="+url, "--window-size=1440,900", "--no-first-run")
			if err := cmd.Start(); err == nil {
				go func() { _ = cmd.Wait() }()
				return nil
			}
		}
	}
	return openURL(url)
}

// ---------------------------------------------------------------- misc

func messageBox(title, text string, isError bool) {
	flags := uintptr(0x40) // MB_ICONINFORMATION
	if isError {
		flags = 0x10 // MB_ICONERROR
	}
	procMessageBoxW.Call(0, uintptr(unsafe.Pointer(u16(text))), uintptr(unsafe.Pointer(u16(title))), flags|0x10000 /* MB_SETFOREGROUND */)
}

var mutexHandle uintptr

func acquireSingleInstance() bool {
	h, _, err := procCreateMutexW.Call(0, 0, uintptr(unsafe.Pointer(u16(`Local\WallKeysAgent`))))
	if h == 0 {
		return true
	}
	if errno, ok := err.(syscall.Errno); ok && errno == 183 { // ERROR_ALREADY_EXISTS
		procCloseHandle.Call(h)
		return false
	}
	mutexHandle = h
	return true
}

func releaseSingleInstance() {
	if mutexHandle != 0 {
		procCloseHandle.Call(mutexHandle)
		mutexHandle = 0
	}
}

const (
	hkcu   = 0x80000001
	runKey = `Software\Microsoft\Windows\CurrentVersion\Run`
	runVal = "WallKeys"
)

func withRunKey(f func(h uintptr) error) error {
	var h uintptr
	if r, _, _ := procRegOpenKeyExW.Call(hkcu, uintptr(unsafe.Pointer(u16(runKey))), 0,
		0x0002|0x0001 /* KEY_SET_VALUE|KEY_QUERY_VALUE */, uintptr(unsafe.Pointer(&h))); r != 0 {
		return fmt.Errorf("can't open the Run registry key (%d)", r)
	}
	defer procRegCloseKey.Call(h)
	return f(h)
}

// migrateLegacyAutostart replaces a "PortalDeck" Run entry (old name) with a WallKeys one.
func migrateLegacyAutostart() {
	had := false
	_ = withRunKey(func(h uintptr) error {
		if r, _, _ := procRegQueryValueEx.Call(h, uintptr(unsafe.Pointer(u16("PortalDeck"))), 0, 0, 0, 0); r == 0 {
			had = true
			procRegDeleteValueW.Call(h, uintptr(unsafe.Pointer(u16("PortalDeck"))))
		}
		return nil
	})
	if had {
		_ = setAutostart(true)
	}
}

func autostartEnabled() bool {
	return withRunKey(func(h uintptr) error {
		if r, _, _ := procRegQueryValueEx.Call(h, uintptr(unsafe.Pointer(u16(runVal))), 0, 0, 0, 0); r != 0 {
			return fmt.Errorf("absent")
		}
		return nil
	}) == nil
}

func setAutostart(on bool) error {
	exe, err := os.Executable()
	if err != nil {
		return err
	}
	return withRunKey(func(h uintptr) error {
		if !on {
			procRegDeleteValueW.Call(h, uintptr(unsafe.Pointer(u16(runVal))))
			return nil
		}
		cmd := `"` + exe + `" --autostart`
		if options.config != "" {
			cmd += ` --config "` + options.config + `"`
		}
		data := utf16.Encode([]rune(cmd + "\x00"))
		if r, _, _ := procRegSetValueExW.Call(h, uintptr(unsafe.Pointer(u16(runVal))), 0, 1, /* REG_SZ */
			uintptr(unsafe.Pointer(&data[0])), uintptr(len(data)*2)); r != 0 {
			return fmt.Errorf("couldn't write the Run registry value (%d)", r)
		}
		return nil
	})
}
