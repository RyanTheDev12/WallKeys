//go:build windows

package main

import (
	"runtime"
	"syscall"
	"unicode/utf16"
	"unsafe"
)

var (
	comdlg32              = syscall.NewLazyDLL("comdlg32.dll")
	ole32                 = syscall.NewLazyDLL("ole32.dll")
	procGetOpenFileNameW  = comdlg32.NewProc("GetOpenFileNameW")
	procCoInitializeEx    = ole32.NewProc("CoInitializeEx")
	procCoUninitialize    = ole32.NewProc("CoUninitialize")
	procDestroyWindow     = user32.NewProc("DestroyWindow")
	procCreateWindowExW2  = user32.NewProc("CreateWindowExW")
	procGetCursorPos2     = user32.NewProc("GetCursorPos")
	procSetForegroundWnd2 = user32.NewProc("SetForegroundWindow")
	procGetModuleHandle2  = kernel32.NewProc("GetModuleHandleW")
)

type openFileName struct {
	lStructSize       uint32
	hwndOwner         uintptr
	hInstance         uintptr
	lpstrFilter       *uint16
	lpstrCustomFilter *uint16
	nMaxCustFilter    uint32
	nFilterIndex      uint32
	lpstrFile         *uint16
	nMaxFile          uint32
	lpstrFileTitle    *uint16
	nMaxFileTitle     uint32
	lpstrInitialDir   *uint16
	lpstrTitle        *uint16
	Flags             uint32
	nFileOffset       uint16
	nFileExtension    uint16
	lpstrDefExt       *uint16
	lCustData         uintptr
	lpfnHook          uintptr
	lpTemplateName    *uint16
	pvReserved        uintptr
	dwReserved        uint32
	FlagsEx           uint32
}

// browseFile shows the standard Windows "Open" dialog and returns the chosen path ("" if cancelled).
func browseFile(title string) (string, error) {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	procCoInitializeEx.Call(0, 2 /* COINIT_APARTMENTTHREADED */)
	defer procCoUninitialize.Call()

	// A tiny topmost owner window so the dialog appears above the editor window.
	var pt struct{ x, y int32 }
	procGetCursorPos2.Call(uintptr(unsafe.Pointer(&pt)))
	hInst, _, _ := procGetModuleHandle2.Call(0)
	owner, _, _ := procCreateWindowExW2.Call(0x8|0x80, /* WS_EX_TOPMOST|WS_EX_TOOLWINDOW */
		uintptr(unsafe.Pointer(u16("STATIC"))), 0, 0x80000000, /* WS_POPUP */
		uintptr(pt.x), uintptr(pt.y), 1, 1, 0, 0, hInst, 0)
	if owner != 0 {
		defer procDestroyWindow.Call(owner)
		procSetForegroundWnd2.Call(owner)
	}

	filter := utf16.Encode([]rune("Programs & shortcuts\x00*.exe;*.lnk;*.bat;*.cmd;*.ps1;*.url;*.msc\x00All files\x00*.*\x00\x00"))
	buf := make([]uint16, 4096)
	ofn := openFileName{
		hwndOwner:    owner,
		lpstrFilter:  &filter[0],
		nFilterIndex: 1,
		lpstrFile:    &buf[0],
		nMaxFile:     uint32(len(buf)),
		lpstrTitle:   u16(title),
		// OFN_FILEMUSTEXIST|OFN_NOCHANGEDIR|OFN_EXPLORER|OFN_ENABLESIZING|OFN_DONTADDTORECENT|OFN_NODEREFERENCELINKS
		Flags: 0x1000 | 0x8 | 0x80000 | 0x800000 | 0x2000000 | 0x100000,
	}
	ofn.lStructSize = uint32(unsafe.Sizeof(ofn))
	r, _, _ := procGetOpenFileNameW.Call(uintptr(unsafe.Pointer(&ofn)))
	if r == 0 {
		return "", nil // cancelled
	}
	return syscall.UTF16ToString(buf), nil
}
