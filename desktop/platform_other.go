//go:build !windows

package main

// Non-Windows build: used for development/testing of the server and editor.

import (
	"errors"
	"fmt"
	"os"
	"os/exec"
	"time"
)

const platformName = "dev (non-Windows)"

var errNotWindows = errors.New("keyboard actions only work on Windows")

func pressKeys(keys []uint16, hold time.Duration) error { return errNotWindows }
func typeText(text string) error                        { return errNotWindows }

func launch(path string, args []string, cwd string) error {
	cmd := exec.Command(path, args...)
	cmd.Dir = cwd
	return cmd.Start()
}

func openURL(u string) error       { return exec.Command("xdg-open", u).Start() }
func openAppWindow(u string) error { return openURL(u) }
func runShell(c, cwd string, _ bool) error {
	cmd := exec.Command("sh", "-c", c)
	cmd.Dir = cwd
	return cmd.Start()
}

func messageBox(title, text string, isError bool) { fmt.Fprintf(os.Stderr, "%s: %s\n", title, text) }
func acquireSingleInstance() bool                 { return true }
func releaseSingleInstance()                      {}
func autostartEnabled() bool                      { return false }
func setAutostart(bool) error                     { return errors.New("start-with-Windows is only available on Windows") }
func runTray(a *App, firstRun bool)               { select {} }

func browseFile(string) (string, error) {
	return "", errors.New("file browsing is only available on Windows")
}

func notifyPairing(device, code string) { logf("pairing request: %s code %s", device, code) }

func migrateLegacyAutostart() {}
