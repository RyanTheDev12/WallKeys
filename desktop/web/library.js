/* WallKeys: pre-designed keys and colour themes for the layout editor. */
'use strict';

// Each preset becomes a button. `needs` tells the editor what the user still has to fill in.
const PRESETS = [
  // ---- Live tiles (values update on the tablet)
  { id: 'cpu', cat: 'Live', label: 'CPU', icon: '🧠', tile: 'cpu' },
  { id: 'ram', cat: 'Live', label: 'RAM', icon: '🧮', tile: 'ram' },
  { id: 'gpu', cat: 'Live', label: 'GPU', icon: '🎮', tile: 'gpu', hint: 'NVIDIA GPUs (via nvidia-smi)' },
  { id: 'gputemp', cat: 'Live', label: 'GPU temp', icon: '🌡️', tile: 'gpu_temp', hint: 'NVIDIA GPUs (via nvidia-smi)' },
  { id: 'disk', cat: 'Live', label: 'Disk', icon: '💾', tile: 'disk' },
  { id: 'uptime', cat: 'Live', label: 'Uptime', icon: '⏱️', tile: 'uptime' },
  { id: 'clock', cat: 'Live', label: 'Clock', icon: '🕒', tile: 'clock' },
  { id: 'date', cat: 'Live', label: 'Date', icon: '📅', tile: 'date' },
  { id: 'weather', cat: 'Live', label: 'Weather', icon: '⛅', tile: 'weather', hint: 'Set your location in Settings → Weather' },

  // ---- Media
  { id: 'play', cat: 'Media', label: 'Play / Pause', icon: '⏯️', color: '#f3722c', action: { type: 'pc', action: 'hotkey', keys: 'media_play_pause' } },
  { id: 'prev', cat: 'Media', label: 'Prev', icon: '⏮️', action: { type: 'pc', action: 'hotkey', keys: 'media_prev' } },
  { id: 'next', cat: 'Media', label: 'Next', icon: '⏭️', action: { type: 'pc', action: 'hotkey', keys: 'media_next' } },
  { id: 'stop', cat: 'Media', label: 'Stop', icon: '⏹️', action: { type: 'pc', action: 'hotkey', keys: 'media_stop' } },
  { id: 'voldown', cat: 'Media', label: 'Vol −', icon: '🔉', action: { type: 'pc', action: 'hotkey', keys: 'volume_down' } },
  { id: 'volup', cat: 'Media', label: 'Vol +', icon: '🔊', action: { type: 'pc', action: 'hotkey', keys: 'volume_up' } },
  { id: 'mute', cat: 'Media', label: 'Mute', icon: '🔇', action: { type: 'pc', action: 'hotkey', keys: 'volume_mute' } },
  { id: 'spotify', cat: 'Media', label: 'Spotify', icon: '🎵', color: '#1db954', action: { type: 'pc', action: 'url', url: 'spotify:' } },

  // ---- System / power
  { id: 'shutdown', cat: 'System', label: 'Shut down', icon: '⏻', color: '#d62839', confirm: true, action: { type: 'pc', action: 'power', op: 'shutdown' } },
  { id: 'restart', cat: 'System', label: 'Restart', icon: '🔄', color: '#f77f00', confirm: true, action: { type: 'pc', action: 'power', op: 'restart' } },
  { id: 'sleep', cat: 'System', label: 'Sleep', icon: '🌙', color: '#3a0ca3', confirm: true, action: { type: 'pc', action: 'power', op: 'sleep' } },
  { id: 'lock', cat: 'System', label: 'Lock', icon: '🔒', color: '#e9ecef', text: '#111111', action: { type: 'pc', action: 'power', op: 'lock' } },
  { id: 'signout', cat: 'System', label: 'Sign out', icon: '🚪', confirm: true, action: { type: 'pc', action: 'power', op: 'signout' } },
  { id: 'monoff', cat: 'System', label: 'Screens off', icon: '🖥️', action: { type: 'pc', action: 'power', op: 'monitor_off' } },
  { id: 'taskmgr', cat: 'System', label: 'Task Manager', icon: '📊', action: { type: 'pc', action: 'hotkey', keys: 'ctrl+shift+esc' } },
  { id: 'desktop', cat: 'System', label: 'Show desktop', icon: '🗔', action: { type: 'pc', action: 'hotkey', keys: 'win+d' } },
  { id: 'snip', cat: 'System', label: 'Snip', icon: '✂️', action: { type: 'pc', action: 'hotkey', keys: 'win+shift+s' } },
  { id: 'clipboard', cat: 'System', label: 'Clipboard', icon: '📋', action: { type: 'pc', action: 'hotkey', keys: 'win+v' } },
  { id: 'copy', cat: 'System', label: 'Copy', icon: '📄', action: { type: 'pc', action: 'hotkey', keys: 'ctrl+c' } },
  { id: 'paste', cat: 'System', label: 'Paste', icon: '📥', action: { type: 'pc', action: 'hotkey', keys: 'ctrl+v' } },
  { id: 'undo', cat: 'System', label: 'Undo', icon: '↩️', action: { type: 'pc', action: 'hotkey', keys: 'ctrl+z' } },
  { id: 'emoji', cat: 'System', label: 'Emoji', icon: '😀', action: { type: 'pc', action: 'hotkey', keys: 'win+period' } },
  { id: 'settings', cat: 'System', label: 'Settings', icon: '⚙️', action: { type: 'pc', action: 'url', url: 'ms-settings:' } },
  { id: 'sound', cat: 'System', label: 'Sound', icon: '🎚️', action: { type: 'pc', action: 'url', url: 'ms-settings:sound' } },

  // ---- Discord (uses Discord's default keybinds; change in Discord → Settings → Keybinds if needed)
  { id: 'dmute', cat: 'Discord', label: 'Discord mute', icon: '🎙️', color: '#5865f2', action: { type: 'pc', action: 'hotkey', keys: 'ctrl+shift+m' } },
  { id: 'ddeafen', cat: 'Discord', label: 'Discord deafen', icon: '🎧', color: '#5865f2', action: { type: 'pc', action: 'hotkey', keys: 'ctrl+shift+d' } },
  { id: 'dopen', cat: 'Discord', label: 'Discord', icon: '💬', color: '#5865f2', action: { type: 'pc', action: 'url', url: 'discord://' } },

  // ---- OBS
  { id: 'orec', cat: 'OBS', label: 'Record', icon: '⏺️', color: '#d00000', action: { type: 'obs', request: 'ToggleRecord' } },
  { id: 'ostream', cat: 'OBS', label: 'Go live', icon: '📡', color: '#d00000', action: { type: 'obs', request: 'ToggleStream' } },
  { id: 'opause', cat: 'OBS', label: 'Pause rec', icon: '⏸️', action: { type: 'obs', request: 'ToggleRecordPause' } },
  { id: 'oreplay', cat: 'OBS', label: 'Save replay', icon: '💾', action: { type: 'obs', request: 'SaveReplayBuffer' } },
  { id: 'ovcam', cat: 'OBS', label: 'Virtual cam', icon: '📷', action: { type: 'obs', request: 'ToggleVirtualCam' } },
  { id: 'oscene', cat: 'OBS', label: 'Scene', icon: '🎬', color: '#7209b7', needs: 'Pick the scene', action: { type: 'obs', request: 'SetCurrentProgramScene', data: { sceneName: '' } } },
  { id: 'omic', cat: 'OBS', label: 'Mute mic', icon: '🎙️', color: '#9d0208', needs: 'Pick the audio input', action: { type: 'obs', request: 'ToggleInputMute', data: { inputName: '' } } },

  // ---- Home Assistant
  { id: 'hlight', cat: 'Home', label: 'Light', icon: '💡', needs: 'Pick the light', light: true, action: { type: 'ha', service: 'light.toggle', data: {} } },
  { id: 'hswitch', cat: 'Home', label: 'Switch', icon: '🔌', needs: 'Pick the switch', light: true, action: { type: 'ha', service: 'switch.toggle', data: {} } },
  { id: 'hscene', cat: 'Home', label: 'Scene', icon: '🎭', color: '#7b2cbf', needs: 'Pick the scene', action: { type: 'ha', service: 'scene.turn_on', data: {} } },
  { id: 'hscript', cat: 'Home', label: 'Script', icon: '📜', color: '#2a9d8f', needs: 'Pick the script', action: { type: 'ha', service: 'script.turn_on', data: {} } },
  { id: 'hmedia', cat: 'Home', label: 'TV play/pause', icon: '📺', needs: 'Pick the media player', light: true, action: { type: 'ha', service: 'media_player.media_play_pause', data: {} } },

  // ---- Launch
  { id: 'browser', cat: 'Launch', label: 'Browser', icon: '🌐', action: { type: 'pc', action: 'url', url: 'https://' } },
  { id: 'explorer', cat: 'Launch', label: 'Files', icon: '📁', action: { type: 'pc', action: 'hotkey', keys: 'win+e' } },
  { id: 'calc', cat: 'Launch', label: 'Calculator', icon: '🧮', action: { type: 'pc', action: 'launch', path: 'calc.exe' } },
  { id: 'notepad', cat: 'Launch', label: 'Notepad', icon: '📝', action: { type: 'pc', action: 'launch', path: 'notepad.exe' } },
  { id: 'terminal', cat: 'Launch', label: 'Terminal', icon: '⌨️', action: { type: 'pc', action: 'launch', path: 'wt.exe' } },
  { id: 'steam', cat: 'Launch', label: 'Steam', icon: '🕹️', color: '#1b2838', action: { type: 'pc', action: 'url', url: 'steam://open/main' } },
  { id: 'app', cat: 'Launch', label: 'App…', icon: '🚀', needs: 'Click Browse… to pick the program', action: { type: 'pc', action: 'launch', path: '' } },

  // ---- Navigation
  { id: 'back', cat: 'Pages', label: 'Back', icon: '↩️', action: { type: 'page', page: 'back' } },
  { id: 'gopage', cat: 'Pages', label: 'Go to page', icon: '📄', needs: 'Pick the page', action: { type: 'page', page: '' } },
];

const PRESET_CATS = ['All', 'Live', 'Media', 'System', 'Discord', 'OBS', 'Home', 'Launch', 'Pages'];

// Tablet colour themes. style: 'raised' (3D keys) or 'flat'.
const THEMES = [
  { id: 'midnight', name: 'Midnight', background: '#101014', button: '#2b2d42', on: '#f9c74f', text: '#ffffff', style: 'raised' },
  { id: 'graphite', name: 'Graphite', background: '#141517', button: '#2f3033', on: '#ff6b2c', text: '#f2f2f2', style: 'raised' },
  { id: 'oled', name: 'OLED Black', background: '#000000', button: '#161616', on: '#ffffff', text: '#ffffff', style: 'flat' },
  { id: 'nord', name: 'Nord', background: '#2e3440', button: '#3b4252', on: '#88c0d0', text: '#eceff4', style: 'raised' },
  { id: 'dracula', name: 'Dracula', background: '#1e1f29', button: '#44475a', on: '#bd93f9', text: '#f8f8f2', style: 'raised' },
  { id: 'ocean', name: 'Ocean', background: '#081822', button: '#123247', on: '#2ec4b6', text: '#e6f6ff', style: 'raised' },
  { id: 'forest', name: 'Forest', background: '#0d1611', button: '#1d3325', on: '#a3d977', text: '#eaf5ec', style: 'raised' },
  { id: 'sunset', name: 'Sunset', background: '#1a0f1f', button: '#3b1f3f', on: '#ff8a5b', text: '#fff1ea', style: 'raised' },
  { id: 'solar', name: 'Solarized', background: '#002b36', button: '#0b3d4a', on: '#b58900', text: '#eee8d5', style: 'flat' },
  { id: 'synth', name: 'Synthwave', background: '#120b24', button: '#2a1650', on: '#ff2bd6', text: '#f5e9ff', style: 'raised' },
  { id: 'light', name: 'Light', background: '#e9ecf2', button: '#ffffff', on: '#4361ee', text: '#1b1d24', style: 'raised' },
  { id: 'paper', name: 'Paper', background: '#f4efe6', button: '#fffaf2', on: '#e76f51', text: '#2b2118', style: 'flat' },
];

const TILE_KINDS = [
  ['', 'None'], ['cpu', 'CPU usage'], ['ram', 'RAM usage'], ['gpu', 'GPU usage (NVIDIA)'], ['gpu_temp', 'GPU temperature (NVIDIA)'],
  ['disk', 'Disk usage'], ['uptime', 'Uptime'], ['clock', 'Clock'], ['date', 'Date'], ['weather', 'Weather'],
];
const TILE_SAMPLE = { cpu: '23%', ram: '61%', gpu: '38%', gpu_temp: '57°', disk: '71%', uptime: '2d 4h', clock: '7:45', date: 'Sun 29', weather: '72°' };
const PC_TILES = ['cpu', 'ram', 'gpu', 'gpu_temp', 'disk', 'uptime'];
