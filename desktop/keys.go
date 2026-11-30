package main

import (
	"fmt"
	"strings"
)

// Virtual-key codes understood in "keys" strings such as "ctrl+shift+m".
var vkNames = map[string]uint16{
	"ctrl": 0x11, "control": 0x11, "lctrl": 0xA2, "rctrl": 0xA3,
	"shift": 0x10, "lshift": 0xA0, "rshift": 0xA1,
	"alt": 0x12, "lalt": 0xA4, "ralt": 0xA5,
	"win": 0x5B, "lwin": 0x5B, "rwin": 0x5C, "apps": 0x5D, "menu": 0x5D,
	"enter": 0x0D, "return": 0x0D, "esc": 0x1B, "escape": 0x1B, "tab": 0x09, "space": 0x20,
	"backspace": 0x08, "delete": 0x2E, "del": 0x2E, "insert": 0x2D, "ins": 0x2D,
	"home": 0x24, "end": 0x23, "pageup": 0x21, "pgup": 0x21, "pagedown": 0x22, "pgdn": 0x22,
	"up": 0x26, "down": 0x28, "left": 0x25, "right": 0x27,
	"printscreen": 0x2C, "prtsc": 0x2C, "pause": 0x13, "capslock": 0x14,
	"numlock": 0x90, "scrolllock": 0x91,
	"minus": 0xBD, "-": 0xBD, "equals": 0xBB, "=": 0xBB, "plus": 0xBB, "comma": 0xBC, ",": 0xBC,
	"period": 0xBE, ".": 0xBE, "slash": 0xBF, "/": 0xBF, "semicolon": 0xBA, ";": 0xBA,
	"quote": 0xDE, "'": 0xDE, "bracketleft": 0xDB, "[": 0xDB, "bracketright": 0xDD, "]": 0xDD,
	"backslash": 0xDC, "\\": 0xDC, "backtick": 0xC0, "`": 0xC0,
	"multiply": 0x6A, "add": 0x6B, "subtract": 0x6D, "decimal": 0x6E, "divide": 0x6F,
	"volume_mute": 0xAD, "volume_down": 0xAE, "volume_up": 0xAF,
	"media_next": 0xB0, "media_prev": 0xB1, "media_stop": 0xB2, "media_play_pause": 0xB3,
	"browser_back": 0xA6, "browser_forward": 0xA7, "browser_refresh": 0xA8, "browser_home": 0xAC,
}

func init() {
	for c := 'a'; c <= 'z'; c++ {
		vkNames[string(c)] = uint16(c - 'a' + 'A')
	}
	for d := 0; d <= 9; d++ {
		vkNames[fmt.Sprint(d)] = uint16(0x30 + d)
		vkNames[fmt.Sprintf("num%d", d)] = uint16(0x60 + d)
	}
	for n := 1; n <= 24; n++ {
		vkNames[fmt.Sprintf("f%d", n)] = uint16(0x6F + n)
	}
}

// Keys that need KEYEVENTF_EXTENDEDKEY.
func isExtendedKey(vk uint16) bool {
	switch vk {
	case 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x28, 0x2C, 0x2D, 0x2E, 0x5B, 0x5C, 0x5D, 0x6F, 0x90, 0xA3, 0xA5:
		return true
	}
	return vk >= 0xA6 && vk <= 0xB7
}

func parseKeys(combo string) ([]uint16, error) {
	var keys []uint16
	for _, part := range strings.Split(strings.ReplaceAll(combo, " ", ""), "+") {
		if part == "" {
			continue
		}
		vk, ok := vkNames[strings.ToLower(part)]
		if !ok {
			return nil, badRequest("unknown key '%s'", part)
		}
		keys = append(keys, vk)
	}
	if len(keys) == 0 {
		return nil, badRequest("no keys given")
	}
	return keys, nil
}
