'use strict';

const assert = require('node:assert/strict');
const { once } = require('node:events');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { PassThrough } = require('node:stream');
const { setTimeout: delay } = require('node:timers/promises');
const { app, session } = require('electron');

const home = fs.mkdtempSync(path.join(os.tmpdir(), 'wiiuu-youtube-tv-'));
const remote = new PassThrough();
const compatibility = process.env.WIIUU_TEST_YOUTUBE_TV_COMPATIBILITY === '1';
const profile = compatibility ? 'compatibility' : 'modern';
const userAgent = compatibility ? /PS4; Leanback Shell/ : /Cobalt\/27.*WiiUU_DESKTOP/;
Object.defineProperty(process, 'stdin', { value: remote });
process.argv.splice(2, process.argv.length, home, '0', '0', profile);

let stage = 'opening the window';
const timeout = setTimeout(() => fail(new Error(`Timed out testing YouTube TV (${profile}) while ${stage}`)), 10_000);
function fail(error) {
    console.error(error);
    app.exit(1);
}
app.once('quit', () => {
    clearTimeout(timeout);
    fs.rmSync(home, { recursive: true, force: true });
});

app.whenReady().then(() => {
    session.defaultSession.protocol.handle('https', request => {
        assert.equal(request.url, 'https://www.youtube.com/tv');
        assert.match(request.headers.get('user-agent'), userAgent);
        return new Response(`<!doctype html><h1>YouTube TV fixture</h1><video></video><script>
            window.keys = [];
            for (const type of ['keydown', 'keyup']) {
                addEventListener(type, event => keys.push([type, event.key, event.isTrusted]));
            }
        </script>`, { headers: { 'content-type': 'text/html' } });
    });
}).catch(fail);

app.once('browser-window-created', (_event, win) => {
    // The host accepts commands after showing the window. Chromium can still drop
    // keyboard input until the page has painted its first frame.
    Promise.all([once(win, 'show'), once(win, 'ready-to-show')])
        .then(() => testWindow(win.webContents))
        .catch(fail);
});

async function testWindow(contents) {
    stage = 'checking the renderer';
    assert.equal(await contents.executeJavaScript('typeof process'), 'undefined');
    assert.match(await contents.executeJavaScript('navigator.userAgent'), userAgent);

    stage = 'checking remote input and the volume overlay';
    const expectedKeys = ['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Enter', 'Escape']
        .flatMap(key => [['keydown', key, true], ['keyup', key, true]]);
    remote.write('Left\nRight\nUp\nDown\nEnter\nEscape\nF10\nVolume 42\n');
    const deadline = Date.now() + 5000;
    let state;
    let overlay;
    do {
        // Poll from Electron's main process so a hidden renderer's timer throttling
        // cannot prevent the smoke test from reading its state.
        state = await contents.executeJavaScript(`({
            keys: window.keys,
            volume: document.querySelector('video').volume,
            overlay: document.querySelector('[role=status]')?.textContent
        })`);
        overlay ??= state.overlay;
        if (state.keys.length >= expectedKeys.length && state.volume === 0.42 && overlay !== undefined) break;
        await delay(20);
    } while (Date.now() < deadline);
    assert.deepEqual(state.keys, expectedKeys, 'Remote commands dispatch trusted key events');
    assert.equal(state.volume, 0.42, 'The remote changes playback volume');
    assert.equal(overlay, 'Volume 42%', 'The volume change displays an overlay');

    stage = 'checking new media and popup blocking';
    assert.equal(await contents.executeJavaScript(`(() => {
        const next = document.body.appendChild(document.createElement('video'));
        next.dispatchEvent(new Event('play'));
        return next.volume;
    })()`), 0.42);
    assert.equal(await contents.executeJavaScript('window.open("https://example.com") === null'), true);
    console.log(`YouTube TV ${profile} profile, navigation, renderer isolation and playback volume passed`);
    remote.end();
}

require('../../resources/plugins/host/youtube-tv.cjs');
