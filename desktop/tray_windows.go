//go:build windows

package main

import (
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
	"unsafe"
)

var (
	procRegisterClassExW       = user32.NewProc("RegisterClassExW")
	procCreateWindowExW        = user32.NewProc("CreateWindowExW")
	procDefWindowProcW         = user32.NewProc("DefWindowProcW")
	procGetMessageW            = user32.NewProc("GetMessageW")
	procTranslateMessage       = user32.NewProc("TranslateMessage")
	procDispatchMessageW       = user32.NewProc("DispatchMessageW")
	procPostQuitMessage        = user32.NewProc("PostQuitMessage")
	procPostMessageW           = user32.NewProc("PostMessageW")
	procCreatePopupMenu        = user32.NewProc("CreatePopupMenu")
	procAppendMenuW            = user32.NewProc("AppendMenuW")
	procTrackPopupMenu         = user32.NewProc("TrackPopupMenu")
	procDestroyMenu            = user32.NewProc("DestroyMenu")
	procGetCursorPos           = user32.NewProc("GetCursorPos")
	procSetForegroundWindow    = user32.NewProc("SetForegroundWindow")
	procLoadImageW             = user32.NewProc("LoadImageW")
	procLoadIconW              = user32.NewProc("LoadIconW")
	procRegisterWindowMessageW = user32.NewProc("RegisterWindowMessageW")
	procSetMenuDefaultItem     = user32.NewProc("SetMenuDefaultItem")
	procGetModuleHandleW       = kernel32.NewProc("GetModuleHandleW")
	procShellNotifyIconW       = shell32.NewProc("Shell_NotifyIconW")
)

type wndClassEx struct {
	cbSize        uint32
	style         uint32
	lpfnWndProc   uintptr
	cbClsExtra    int32
	cbWndExtra    int32
	hInstance     uintptr
	hIcon         uintptr
	hCursor       uintptr
	hbrBackground uintptr
	lpszMenuName  *uint16
	lpszClassName *uint16
	hIconSm       uintptr
}

type notifyIconData struct {
	cbSize           uint32
	hWnd             uintptr
	uID              uint32
	uFlags           uint32
	uCallbackMessage uint32
	hIcon            uintptr
	szTip            [128]uint16
	dwState          uint32
	dwStateMask      uint32
	szInfo           [256]uint16
	uVersion         uint32
	szInfoTitle      [64]uint16
	dwInfoFlags      uint32
	guidItem         [16]byte
	hBalloonIcon     uintptr
}

type winMsg struct {
	hwnd    uintptr
	message uint32
	wParam  uintptr
	lParam  uintptr
	time    uint32
	ptX     int32
	ptY     int32
	private uint32
}

const (
	wmApp          = 0x8000
	wmTray         = wmApp + 1
	wmDestroy      = 0x0002
	wmCommand      = 0x0111
	wmNull         = 0x0000
	wmLButtonUp    = 0x0202
	wmLButtonDbl   = 0x0203
	wmRButtonUp    = 0x0205
	nimAdd         = 0
	nimModify      = 1
	nimDelete      = 2
	nifMessage     = 0x1
	nifIcon        = 0x2
	nifTip         = 0x4
	nifInfo        = 0x10
	mfString       = 0x0
	mfGrayed       = 0x1
	mfChecked      = 0x8
	mfSeparator    = 0x800
	tpmRightButton = 0x2
	tpmReturnCmd   = 0x100

	idOpen = iota + 100
	idAutostart
	idFolder
	idLog
	idQuit
)

type tray struct {
	app        *App
	hwnd       uintptr
	icon       uintptr
	taskbarMsg uint32
}

var theTray *tray

func copyU16(dst []uint16, s string) {
	src := syscall.StringToUTF16(s)
	if len(src) > len(dst) {
		src = append(src[:len(dst)-1], 0)
	}
	copy(dst, src)
}

func (t *tray) nid() notifyIconData {
	var n notifyIconData
	n.cbSize = uint32(unsafe.Sizeof(n))
	n.hWnd = t.hwnd
	n.uID = 1
	return n
}

func (t *tray) tooltip() string {
	addr := "port " + strconv.Itoa(t.app.port)
	if ips := lanAddresses(); len(ips) > 0 {
		addr = ips[0] + ":" + strconv.Itoa(t.app.port)
	}
	return "WallKeys - " + addr
}

func (t *tray) add() {
	n := t.nid()
	n.uFlags = nifMessage | nifIcon | nifTip
	n.uCallbackMessage = wmTray
	n.hIcon = t.icon
	copyU16(n.szTip[:], t.tooltip())
	procShellNotifyIconW.Call(nimAdd, uintptr(unsafe.Pointer(&n)))
}

func (t *tray) balloon(title, text string) {
	n := t.nid()
	n.uFlags = nifInfo
	copyU16(n.szInfoTitle[:], title)
	copyU16(n.szInfo[:], text)
	n.dwInfoFlags = 1 // NIIF_INFO
	procShellNotifyIconW.Call(nimModify, uintptr(unsafe.Pointer(&n)))
}

func notifyPairing(device, code string) {
	if theTray != nil {
		theTray.balloon("Tablet wants to connect",
			device+" is asking to pair (code "+code+"). Click to approve in the editor.")
	}
}

func (t *tray) remove() {
	n := t.nid()
	procShellNotifyIconW.Call(nimDelete, uintptr(unsafe.Pointer(&n)))
}

func appendMenu(m uintptr, flags uint32, id int, text string) {
	var p uintptr
	if text != "" {
		p = uintptr(unsafe.Pointer(u16(text)))
	}
	procAppendMenuW.Call(m, uintptr(flags), uintptr(id), p)
}

func (t *tray) showMenu() {
	m, _, _ := procCreatePopupMenu.Call()
	appendMenu(m, mfString, idOpen, "Open Layout Editor")
	procSetMenuDefaultItem.Call(m, idOpen, 0)
	appendMenu(m, mfString|mfGrayed, 0, strings.TrimPrefix(t.tooltip(), "WallKeys - ")+"  (running)")
	appendMenu(m, mfSeparator, 0, "")
	flags := uint32(mfString)
	if autostartEnabled() {
		flags |= mfChecked
	}
	appendMenu(m, flags, idAutostart, "Start with Windows")
	appendMenu(m, mfString, idFolder, "Open Config Folder")
	appendMenu(m, mfString, idLog, "View Log")
	appendMenu(m, mfSeparator, 0, "")
	appendMenu(m, mfString, idQuit, "Quit WallKeys")

	var pt struct{ x, y int32 }
	procGetCursorPos.Call(uintptr(unsafe.Pointer(&pt)))
	procSetForegroundWindow.Call(t.hwnd)
	cmd, _, _ := procTrackPopupMenu.Call(m, tpmRightButton|tpmReturnCmd, uintptr(pt.x), uintptr(pt.y), 0, t.hwnd, 0)
	procPostMessageW.Call(t.hwnd, wmNull, 0, 0)
	procDestroyMenu.Call(m)

	switch int(cmd) {
	case idOpen:
		go t.app.openEditor()
	case idAutostart:
		if err := setAutostart(!autostartEnabled()); err != nil {
			messageBox("WallKeys", err.Error(), true)
		}
	case idFolder:
		_ = openURL(filepath.Dir(t.app.path))
	case idLog:
		_ = openURL(filepath.Join(dataDir(), "wallkeys.log"))
	case idQuit:
		procPostQuitMessage.Call(0)
	}
}

func (t *tray) wndProc(hwnd uintptr, msg uint32, wParam, lParam uintptr) uintptr {
	switch {
	case msg == wmTray:
		switch uint32(lParam & 0xFFFF) {
		case wmLButtonUp, wmLButtonDbl:
			go t.app.openEditor()
		case wmRButtonUp:
			t.showMenu()
		case 0x405: // NIN_BALLOONUSERCLICK
			go t.app.openEditor()
		}
		return 0
	case t.taskbarMsg != 0 && msg == t.taskbarMsg: // Explorer restarted
		t.add()
		return 0
	case msg == wmDestroy:
		procPostQuitMessage.Call(0)
		return 0
	}
	r, _, _ := procDefWindowProcW.Call(hwnd, uintptr(msg), wParam, lParam)
	return r
}

func loadTrayIcon() uintptr {
	ico, err := assets.ReadFile("assets/icon.ico")
	if err == nil {
		p := filepath.Join(dataDir(), "wallkeys.ico")
		if os.WriteFile(p, ico, 0o644) == nil {
			h, _, _ := procLoadImageW.Call(0, uintptr(unsafe.Pointer(u16(p))), 1 /* IMAGE_ICON */, 0, 0,
				0x10|0x40 /* LR_LOADFROMFILE|LR_DEFAULTSIZE */)
			if h != 0 {
				return h
			}
		}
	}
	h, _, _ := procLoadIconW.Call(0, 32512 /* IDI_APPLICATION */)
	return h
}

func runTray(app *App, firstRun bool) {
	t := &tray{app: app, icon: loadTrayIcon()}
	theTray = t
	hInst, _, _ := procGetModuleHandleW.Call(0)
	className := u16("WallKeysTray")
	wc := wndClassEx{
		lpfnWndProc: syscall.NewCallback(func(h, m, w, l uintptr) uintptr {
			return t.wndProc(h, uint32(m), w, l)
		}),
		hInstance:     hInst,
		lpszClassName: className,
		hIcon:         t.icon,
		hIconSm:       t.icon,
	}
	wc.cbSize = uint32(unsafe.Sizeof(wc))
	procRegisterClassExW.Call(uintptr(unsafe.Pointer(&wc)))
	t.hwnd, _, _ = procCreateWindowExW.Call(0, uintptr(unsafe.Pointer(className)),
		uintptr(unsafe.Pointer(u16("WallKeys"))), 0, 0, 0, 0, 0, 0, 0, hInst, 0)
	if t.hwnd == 0 {
		logf("tray: CreateWindowEx failed; running without a tray icon")
		select {}
	}
	tm, _, _ := procRegisterWindowMessageW.Call(uintptr(unsafe.Pointer(u16("TaskbarCreated"))))
	t.taskbarMsg = uint32(tm)
	t.add()
	onExit = append(onExit, t.remove)
	if firstRun {
		t.balloon("WallKeys is running",
			"It lives here in the system tray. Click the icon to edit your button layouts.")
	}

	var m winMsg
	for {
		r, _, _ := procGetMessageW.Call(uintptr(unsafe.Pointer(&m)), 0, 0, 0)
		if int32(r) <= 0 {
			break
		}
		procTranslateMessage.Call(uintptr(unsafe.Pointer(&m)))
		procDispatchMessageW.Call(uintptr(unsafe.Pointer(&m)))
	}
}
