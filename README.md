# WallKeys

**Turn old tablets into wall-mounted, Stream Deck–style touch panels for your PC, Home Assistant and OBS.**

WallKeys was built to give discontinued Meta Portal smart displays a second life, but the tablet app runs on any Android 8+ tablet. A small Windows app sits in the tray, runs your button presses, and gives you a visual layout editor.

![Layout editor](docs/screenshots/editor.png)

## Features

| Feature | What it does | Status |
|---|---|---|
| **Visual layout editor** | Live preview of the tablet screen, with pages, drag and drop, copy and paste, undo and redo | ✅ Available |
| **Custom buttons** | Labels, emoji or your own images, and button and text colours | ✅ Available |
| **Keyboard shortcuts** | Record them by pressing the keys. Supports media and volume keys and F13–F24 | ✅ Available |
| **PC actions** | Type text, open apps, files or URLs (with a native Browse dialog), and run commands (off by default) | ✅ Available |
| **Home Assistant** | Call any service. Entities and services are listed straight from your HA | ✅ Available |
| **State lights** | Buttons light up while a Home Assistant entity is on, and can show its state | ✅ Available |
| **OBS Studio** | Switch scenes, mute inputs, record, stream, save the replay buffer, toggle the virtual camera, or send any WebSocket v5 request | ✅ Available |
| **Macros** | Chain steps across PC, Home Assistant and OBS, with waits in between | ✅ Available |
| **Multiple PCs** | Link a streaming PC (or several), and choose per button which PC runs it | ✅ Available |
| **Tap-to-pair** | The tablet finds PCs on your network. Click **Allow** on the PC and you're connected, with no token to type | ✅ Available |
| **Live updates** | Saving in the editor updates every tablet within a few seconds | ✅ Available |
| **Offline-tolerant** | Tablets cache the layout, and Home Assistant and OBS buttons keep working when the PC is off | ✅ Available |
| **Kiosk mode** | Run WallKeys as the tablet's home screen | 🟨 Available / Not fully working on all devices |
| **Activity log** | A live view of button presses arriving at the PC | ✅ Available |
| **Single-file PC app** | One `WallKeys.exe` with no installer, no runtime and no admin rights. It uses the Go standard library only | ✅ Available |
| **Live tiles** | CPU, RAM, GPU (NVIDIA), GPU temperature, disk, uptime, clock, date and weather keys that update on the tablet | ✅ Available |
| **Color themes** | 12 one-click themes (Midnight, OLED, Nord, Dracula, Synthwave, Light…) with raised 3D or flat keys | ✅ Available |
| **Power keys** | Shut down, restart, sleep, hibernate, lock, sign out and screens off. Risky keys need a second tap to confirm. | ✅ Available |
| **Sleep with PC** | The tablet screen goes dark when the PC shuts down or sleeps, and wakes when WallKeys starts again | ✅ Available |
| **Wake-on-LAN** | A "Turn on PC" button on the dark tablet screen | ✅ Available |

### Coming soon

| Feature | What it will do | Status |
|---|---|---|
| **USB Wired Support** | Connect your tablet to your computer via USB to allow control instead of a WiFi connection | 🛠️ Planned |
| **Live OBS status** | Buttons show whether recording or streaming is on, the current scene, and the mute state | 🛠️ Planned |
| **Sliders and dials** | Controls for volume, light brightness and OBS audio levels | 🛠️ Planned |
| **Now-playing tile** | Track title and artwork for whatever is playing on the PC | 🛠️ Planned |
| **Home Assistant sensor tiles** | Show any HA sensor (temperature, power use, door state) as a live tile | 🛠️ Planned |
| **Info tiles** | Show Home Assistant sensors, a clock, or PC stats (CPU/GPU) on the grid | 🛠️ Planned |
| **Per-tablet layouts** | Give each tablet its own start page or a completely different layout | 🛠️ Planned |
| **Long-press and double-tap** | A second action on the same button | 🛠️ Planned |
| **Folders** | Nested button groups that open in place, as on a Stream Deck | 🛠️ Planned |
| **macOS and Linux PC Support** | The same companion app and editor on other desktop platforms | 💡 Idea |
| **App-aware profiles** | Switch pages automatically based on the active window on the PC | 💡 Idea |
| **Plugins** | Community actions, e.g. Discord, Spotify, Streamer.bot | 💡 Idea |

Have an idea? [Open an issue](../../issues).

```
 Tablet (WallKeys app) ──HTTP :8765──▶  WallKeys.exe on each PC   (keys, typing, apps, URLs, commands;
        │                               └─ tray icon + editor       main PC also serves the layout)
        ├──REST :8123──▶  Home Assistant
        └──WebSocket :4455──▶  OBS Studio
```

## Quick start

### 1. On the PC

1. Download `WallKeys.exe` from [Releases](../../releases) (or [build it](#building-from-source)) and put it somewhere permanent, e.g. `%LOCALAPPDATA%\WallKeys\`.
2. Run it. When Windows Firewall asks, allow it on **private** networks.
3. A tray icon appears and the layout editor opens. Click the tray icon any time to reopen it. Right-click it for **Start with Windows**, **Open Config Folder**, **View Log** and **Quit**.

### 2. On the tablet

1. Download `WallKeys.apk` directly to your PC or Tablet. To install from a PC, simply run the file `install-apk.bat` **(Needs to be connected via ADB to install from a PC.)**.
2. Open WallKeys. It lists the PCs running WallKeys on your network. Tap yours.
3. Check that the 4-digit code on the tablet matches the prompt on the PC, then click **Allow**. That's it.

If the tablet and PC are on different VLANs, use **Enter address manually** with the IP, port and token from **Settings → Connect a tablet** in the editor.

**Kiosk mode (optional):** `adb shell pm enable com.wallkeys/.HomeAlias` makes WallKeys selectable as the home screen. Undo it with `pm disable`.

### 3. Multiple PCs (e.g. a streaming PC)

1. Run `WallKeys.exe` on the other PC as well.
2. In the **main** PC's editor, go to **Settings → Other PCs → + Add a PC → Link**, then click **Allow** on the other PC.
3. Each PC button now has a **Run on** choice.

The main PC holds the layout. Tablets send each action straight to the PC it targets.

## Screenshots

| Settings | Pairing a tablet |
|---|---|
| ![Settings](docs/screenshots/settings.png) | ![Pairing](docs/screenshots/pairing.png) |

## Building from source

**Windows app:** you need [Go](https://go.dev/dl/) 1.22+.

```
desktop\build.bat            # Windows → WallKeys.exe in the repo root
./desktop/build.sh           # Linux/macOS cross-compile (regenerates the icon/version resource)
```

**Tablet app:** run `build-apk.bat`.
* It downloads a private toolchain (Java 17, the Android SDK and Gradle, about 1 GB) into `.buildtools\` on first run. Nothing is installed system-wide.
* It builds `WallKeys.apk`, and can install it over adb.
* Or open `android/` in Android Studio and choose **Build → Build APK(s)**.

## Layout file

Everything lives in `%APPDATA%\WallKeys\config.json`. A `config.json` next to the exe switches it to portable mode. Button images go in the `icons\` folder next to it.

The editor is the easy way to change the layout. Hand edits are picked up automatically too.

```jsonc
{
  "agent": { "port": 8765, "token": "…", "allow_shell": false },   // never sent to tablets
  "grid": { "columns": 5, "rows": 3 },
  "theme": { "background": "#101014", "button": "#2b2d42", "on": "#f9c74f" },
  "homeassistant": { "url": "http://192.168.1.10:8123", "token": "…" },
  "obs": { "host": "192.168.1.60", "port": 4455, "password": "…" },
  "pcs": [ { "id": "stream-pc", "name": "STREAM-PC", "host": "192.168.1.60", "port": 8765, "token": "…" } ],
  "pages": [
    { "id": "main", "name": "Main", "buttons": [
      { "label": "Mic mute", "icon": "🎙️", "color": "#9d0208",
        "action": { "type": "pc", "action": "hotkey", "keys": "ctrl+shift+m" } },
      { "label": "Go live", "icon": "🚀", "action": { "type": "multi", "steps": [
        { "type": "obs", "request": "SetCurrentProgramScene", "data": { "sceneName": "Starting Soon" } },
        { "type": "obs", "request": "StartStream" },
        { "type": "delay", "ms": 3000 },
        { "type": "pc", "pc": "stream-pc", "action": "hotkey", "keys": "f13" } ] } },
      { "label": "Office", "icon": "💡", "state_entity": "light.office",
        "action": { "type": "ha", "service": "light.toggle", "data": { "entity_id": "light.office" } } },
      {},
      { "label": "OBS", "icon": "🎬", "action": { "type": "page", "page": "obs" } }
    ] }
  ]
}
```

| Action `type` | Fields |
|---|---|
| `pc` | `action`: `hotkey` (`keys`, `hold_ms`), `text` (`text`), `launch` (`path`, `args`, `cwd`), `url` (`url`), or `shell` (`command`, `cwd`, `show_window`). Optional `pc`: the id of a linked PC. |
| `ha` | `service` (`domain.service`) and `data` |
| `obs` | `request` (any OBS WebSocket v5 request type) and `data` |
| `page` | `page`: a page id, or `back` |
| `multi` | `steps`: a list of actions. Use `{ "type": "delay", "ms": 500 }` for a pause. |

**Key names:**
* Modifiers: `ctrl shift alt win`
* Letters and numbers: `a–z 0–9 num0–num9 f1–f24`
* Editing and navigation: `enter esc tab space backspace delete insert home end pageup pagedown up down left right printscreen`
* Media: `media_play_pause media_next media_prev media_stop volume_up volume_down volume_mute`
* Punctuation: `minus equals comma period slash semicolon quote bracketleft bracketright backslash backtick`

## Security

- Tablets authenticate with a per-PC token. Pairing hands the token over only after someone clicks **Allow** on that PC. Pairing requests expire after 3 minutes and are rate-limited.
- The editor listens on `127.0.0.1` only and needs a per-session key, so other machines and websites can't reach it.
- The Home Assistant token, OBS password and linked-PC tokens are sent to paired tablets, because tablets call those services directly. Treat paired tablets as trusted devices on a trusted network.
- Shell commands are off by default and are controlled per PC.

## Troubleshooting

| Symptom | Fix |
|---|---|
| The tablet finds no PCs | Make sure `WallKeys.exe` is running and allowed through the firewall, and that both devices are on the same subnet. Discovery scans the tablet's /24. Otherwise, use manual entry. |
| HTTP 401 | The token doesn't match. Pair again. |
| A hotkey does nothing | The focused window is elevated, so run WallKeys as admin to send keys to admin apps. Some apps only read hotkeys while they're focused. Bindings on F13–F24 are the most reliable. |
| OBS errors | Enable WebSocket in OBS (Tools → WebSocket Server Settings), use the PC's LAN IP rather than `localhost`, and allow port 4455. Scene names are case-sensitive. |
| The editor says "session not found" | Reopen it from the tray icon. |
| Upgrading from "Portal Deck" | Your layout and auto-start setting are migrated automatically. The tablet app has a new package name, so install `WallKeys.apk` and pair again. `build-apk.bat` offers to remove the old app. |

## Disclaimer

WallKeys is an independent project, not affiliated with or endorsed by Meta Platforms or Elgato. "Portal" and "Stream Deck" are trademarks of their respective owners and are used here only to describe compatibility.
