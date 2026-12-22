'use strict';

const { app, BrowserWindow, Menu, screen } = require('electron');
const path = require('node:path');
const readline = require('node:readline');

const tvUrl = 'https://www.youtube.com/tv';
const ps4UserAgent = 'Mozilla/5.0 (PS4; Leanback Shell) Gecko/20100101 Firefox/65.0 LeanbackShell/01.00.01.75 Sony PS4/ (PS4, , no, CH)';
const remoteKeys = new Set(['Left', 'Right', 'Up', 'Down', 'Enter', 'Escape']);
const [home, x, y, profile] = process.argv.slice(2);
const position = { x: Number(x), y: Number(y) };
if (!home || !Number.isInteger(position.x) || !Number.isInteger(position.y)) {
    throw new Error('YouTube TV requires a WII-UU profile and TV position');
}

app.setPath('userData', path.join(home, 'plugin-data', 'youtube-tv'));

function modernUserAgent() {
    const arm64 = process.arch === 'arm64';
    const [system, model] = {
        darwin: ['Macintosh; Intel Mac OS X 10_15_7', 'macOS'],
        win32: ['Windows NT 10.0; Win64; x64', 'Windows'],
        linux: [arm64 ? 'X11; Linux aarch64' : 'X11; Linux x86_64', 'Linux']
    }[process.platform];
    const chipset = arm64 ? 'arm64' : 'x8664';
    // The Chromium-based Cobalt TV profile gets the modern player build from YouTube.
    return `Mozilla/5.0 (${system}) Cobalt/27.lts.3.1040976-gold (unlike Gecko) v8/13.8.258.54-jit gles Starboard/18, `
        + `WiiUU_DESKTOP_${chipset}_${new Date().getFullYear()}/1.0 (WiiUU, ${model})`;
}

function permitted(url) {
    const target = new URL(url);
    if (target.username || target.password) return false;
    if (target.origin === 'https://consent.youtube.com') return true;
    return target.origin === 'https://www.youtube.com'
        && (target.pathname === '/tv' || target.pathname.startsWith('/tv/'));
}

function fail(error) {
    console.error('YouTube TV:', error.message);
    app.exit(1);
}

// Runs in an isolated renderer world. The site receives no native capability.
function showPlaybackVolume(level) {
    let hud = globalThis.wiiuuVolumeHud;
    if (!hud) {
        const element = document.createElement('div');
        element.setAttribute('role', 'status');
        element.style.cssText = 'position:fixed;top:24px;right:24px;z-index:2147483647;pointer-events:none;'
            + 'padding:14px 20px;border-radius:12px;background:#181c24;color:white;font:600 19px system-ui;';
        hud = globalThis.wiiuuVolumeHud = { element, timer: null, level };
        document.addEventListener('play', event => {
            if (event.target instanceof HTMLMediaElement) event.target.volume = hud.level / 100;
        }, true);
    }
    hud.level = level;
    for (const media of document.querySelectorAll('audio,video')) media.volume = level / 100;
    hud.element.textContent = 'Volume ' + level + '%';
    const fullscreen = document.fullscreenElement;
    (fullscreen && !(fullscreen instanceof HTMLMediaElement) ? fullscreen : document.body).append(hud.element);
    clearTimeout(hud.timer);
    hud.timer = setTimeout(() => hud.element.remove(), 1500);
}

app.whenReady().then(async () => {
    Menu.setApplicationMenu(null);
    const { bounds } = screen.getDisplayNearestPoint(position);
    const win = new BrowserWindow({
        ...bounds, show: false, fullscreen: process.platform !== 'darwin', simpleFullscreen: process.platform === 'darwin',
        backgroundColor: '#0f0f0f', title: 'YouTube TV',
        webPreferences: {
            sandbox: true, contextIsolation: true, nodeIntegration: false,
            webSecurity: true, webviewTag: false
        }
    });
    const contents = win.webContents;
    contents.session.setPermissionRequestHandler((_contents, _permission, callback) => callback(false));
    contents.session.setPermissionCheckHandler(() => false);
    contents.session.on('will-download', event => event.preventDefault());
    contents.setWindowOpenHandler(() => ({ action: 'deny' }));
    contents.on('will-navigate', event => {
        if (!permitted(event.url)) event.preventDefault();
    });
    contents.on('will-redirect', event => {
        if (event.isMainFrame && !permitted(event.url)) event.preventDefault();
    });
    contents.on('before-input-event', (event, input) => {
        if (input.type !== 'keyDown') return;
        if (input.key === 'F10' || ((input.control || input.meta) && input.key.toLowerCase() === 'q')) {
            event.preventDefault();
            win.close();
        }
    });
    contents.on('render-process-gone', (_event, details) => fail(new Error(details.reason)));

    // The main process receives a fixed set of remote commands from WII-UU over stdin.
    // No preload or renderer IPC is exposed to the website.
    let loaded = false;
    let volume = null;
    const applyVolume = () => {
        if (volume === null || win.isDestroyed()) return;
        contents.executeJavaScriptInIsolatedWorld(1101, [{ code: `(${showPlaybackVolume})(${volume})` }])
            .catch(error => console.error('YouTube TV volume:', error.message));
    };
    const remote = readline.createInterface({ input: process.stdin, terminal: false });
    remote.on('line', keyCode => {
        const setting = /^Volume (100|[0-9]{1,2})$/.exec(keyCode);
        if (setting) {
            volume = Number(setting[1]);
            if (loaded) applyVolume();
            return;
        }
        if (!loaded || win.isDestroyed() || !remoteKeys.has(keyCode)) return;
        contents.sendInputEvent({ type: 'keyDown', keyCode });
        contents.sendInputEvent({ type: 'keyUp', keyCode });
    });
    contents.on('did-finish-load', applyVolume);
    remote.on('close', () => app.quit());

    const timeout = setTimeout(() => fail(new Error('The TV page took too long to load')), 30_000);
    try {
        contents.setUserAgent(profile === 'compatibility' ? ps4UserAgent : modernUserAgent());
        await win.loadURL(tvUrl);
        loaded = true;
        win.show();
    } finally {
        clearTimeout(timeout);
    }
}).catch(fail);

app.on('window-all-closed', () => app.quit());
