'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { PassThrough } = require('node:stream');
const { app, session } = require('electron');

const home = fs.mkdtempSync(path.join(os.tmpdir(), 'wiiuu-youtube-tv-'));
const remote = new PassThrough();
const compatibility = process.env.WIIUU_TEST_YOUTUBE_TV_COMPATIBILITY === '1';
const profile = compatibility ? 'compatibility' : 'modern';
const userAgent = compatibility ? /PS4; Leanback Shell/ : /Cobalt\/27.*WiiUU_DESKTOP/;
Object.defineProperty(process, 'stdin', { value: remote });
process.argv.splice(2, process.argv.length, home, '0', '0', profile);

const timeout = setTimeout(() => fail(new Error('Timed out testing YouTube TV')), 10_000);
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
        return new Response(`<video></video><script>
            window.keys = [];
            for (const type of ['keydown', 'keyup']) {
                addEventListener(type, event => keys.push([type, event.key, event.isTrusted]));
            }
        </script>`, { headers: { 'content-type': 'text/html' } });
    });
}).catch(fail);

app.once('browser-window-created', (_event, win) => {
    const contents = win.webContents;
    contents.once('did-finish-load', () => {
        setImmediate(async () => {
            try {
                assert.equal(await contents.executeJavaScript('typeof process'), 'undefined');
                assert.match(await contents.executeJavaScript('navigator.userAgent'), userAgent);
                remote.write('Left\nRight\nUp\nDown\nEnter\nEscape\nF10\nVolume 42\n');
                const events = await contents.executeJavaScript(`new Promise(resolve => {
                    const timer = setInterval(() => {
                        if (keys.length >= 12 && document.querySelector('video').volume === 0.42) {
                            clearInterval(timer);
                            resolve(keys);
                        }
                    }, 20);
                })`);
                assert.deepEqual(events, ['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Enter', 'Escape']
                    .flatMap(key => [['keydown', key, true], ['keyup', key, true]]));
                assert.equal(await contents.executeJavaScript('document.querySelector("[role=status]").textContent'), 'Volume 42%');
                assert.equal(await contents.executeJavaScript(`(() => {
                    const next = document.body.appendChild(document.createElement('video'));
                    next.dispatchEvent(new Event('play'));
                    return next.volume;
                })()`), 0.42);
                assert.equal(await contents.executeJavaScript('window.open("https://example.com") === null'), true);
                console.log(`YouTube TV ${profile} profile, navigation, renderer isolation and playback volume passed`);
                remote.end();
            } catch (error) {
                fail(error);
            }
        });
    });
});

require('../../resources/plugins/host/youtube-tv.cjs');
