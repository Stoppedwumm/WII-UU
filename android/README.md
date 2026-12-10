# WII-UU for Android

Android 8+ handheld/phone app, including local Choccy Milk emulation and a native remote GamePad.

## CrossMatcha (Xbox Cloud Gaming)

The Android home menu now has a **CrossMatcha** tile and a Settings entry. The app
remembers the last selected mode.

- **Chrome mode** opens `https://www.xbox.com/play` in an in-app Android Chromium
  **WebView**, with JavaScript and DOM storage enabled. Microsoft login, cloud gaming
  eligibility, controller support, and playback depend on the Android System WebView
  version and Microsoft's browser compatibility rules. A WebView is not the standalone
  Chrome app; streaming may be refused or some gamepad features may not work.
- **Native mode (experimental)** uses Android WebRTC with a native video surface,
  audio reception and physical gamepad input. Sign in using the Microsoft device
  code, then choose an entitled Xbox Cloud Gaming title. The player connects
  directly to Xbox services without a WII-UU host or embedded browser for playback.
  Authentication and streaming compatibility have not yet been verified on a real
  device. Login credentials are held in memory; persistent sign-in is not supported.
  The APK build downloads a pinned WebRTC AAR from Maven Central, or accepts a local
  AAR through WIIUU_WEBRTC_AAR.

Use **Switch mode** in CrossMatcha to change the selection.

## Connect to a PC or WII-UU console

1. Update WII-UU on the host as well as the Android app. Start its GamePad server.
2. On Android, open **Settings → Connect to WII-UU**. Enter the console's LAN IP/hostname, GamePad port (the **same port as the browser**, default **8080**), and the pairing code shown on the console.
3. Launch the game on the console. Android shows its **second** screen; the console continues to show the TV screen. Physical handheld/gamepad buttons, both sticks, triggers and touchscreen input go to the console's existing input router, virtual controllers and DSU integration. Back disconnects.
4. For a dual-screen Android handheld or attached monitor, Android automatically opens the **TV** view on the first display exposed as a presentation display, leaving the second screen on the app's display. Hardware must expose the second display through Android's DisplayManager; ordinary mirrored displays cannot show an independent image. **Switch TV / second screen** selects the handheld view and retries a failed connection.

Phones without a gamepad get multitouch buttons; touches starting outside the button areas reach the streamed screen. The video keeps its aspect ratio, with touch coordinates mapped to the picture rather than its black bars. The host needs screen streaming enabled and the usual permissions/backends for the game being played. The native transport currently carries JPEG video and input; audio stays on the console. It does not replace the game library/launcher UI: launch games on the console.

The host settings in `config.properties` are `server.native=true` and `server.port=8080`. HTTP/browser and native clients share this single public TCP port: WII-UU detects the WGP1 handshake or HTTP request on each connection. If your browser GamePad is on port 8081, enter 8081 in Android as well. Older `server.nativePort` settings are ignored; there is no separate native listening port. Previously saved Android port values are kept, so change them to match the browser's port if needed. Allow the shared port through the LAN firewall. HTTPS retains its existing separate port. Native mode is a direct **trusted LAN** connection, not an internet relay; its pairing and traffic are not encrypted. Do not forward the native port to the internet. Use a private VPN for remote access.

## Updates and CI signing

**Settings → Check for updates** reads `android-update.json` and the APK from `https://wiiuu.stoppedwumm.net/android/`. It compares Android's installed version code, asks before downloading, verifies SHA-256, package identity, version and the existing signing certificate, then opens Android's installer. If necessary it first opens Android's permission screen for installing from WII-UU. Android always confirms installation. A download/check failure leaves the installed app intact.

The regular **Build** workflow now builds Android alongside desktop WII-UU on every push, pull request and manual build. It tests the native protocol, produces an APK artifact, and attaches the APK and SHA-256 update manifest to published versioned releases. Website staging takes the newest Android APK from the published stable/beta releases and updates both `/download/WII-UU-Android.apk` and `/android/android-update.json` in the same GitHub Pages deployment. No custom GitHub Actions variables or secrets are required **for building and publishing**. The toolchain is Android platform 35, build-tools 35.0.0 and NDK 27.2.12479018. APK versions use `1.1.RUN.ATTEMPT` and version codes `10000 + RUN*100 + ATTEMPT` (where RUN is the **Build** workflow's run number).

**Android signing limitation:** Without a persistently protected signing key, each hosted runner generates a new temporary signing key, so new APKs cannot update existing installations in place. The website and its checksum feed will update automatically, but Android may require a manual uninstall/reinstall to move to a newly built APK. Back up app data and saves before uninstalling. A genuine in-app update channel must reuse one secure signing certificate across builds, which requires a persistent protected keystore (for example an Actions secret or a signing service). Do not commit the signing private key to a public repository.

## Local build

```sh
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_NDK="$ANDROID_HOME/ndk/27.2.12479018"
export VERSION_NAME=1.1.0 VERSION_CODE=10001
sh android/build-android.sh
```

Install platform 35, build-tools 35.0.0 and the NDK first. Output: `android/build/WII-UU-Android.apk`. `WIIUU_KEYSTORE` and `WIIUU_KEYSTORE_PASS` select an existing signing key; otherwise the script creates `~/.wiiuu-android.keystore` on its first run. Keep it for subsequent builds. The menu displays the APK's actual version.

## WGP1 native protocol

Big-endian Java DataInput/DataOutput encoding; text uses length-prefixed **modified UTF-8** (`writeUTF`), with limits checked before allocation. Native TCP connections use the same public port as HTTP. Each native connection starts with magic `0x57475031` (`WGP1`), then one type byte:

| Type | Client handshake | Server reply | Following messages |
| --- | --- | --- | --- |
| 0, control | Pairing code (UTF, ≤16 bytes) | Random session token (UTF) | Client sends input text (UTF, ≤2048 bytes), including an empty heartbeat at least every second |
| 1, video | Session token (UTF, ≤64 bytes), mode (`tv` or `second`, UTF) | None | Client sends byte `1` for the latest frame; server replies sequence (int64), JPEG size (int32), then JPEG bytes; size 0 means no new frame |

Control sends the existing `b NAME 0/1`, `s INDEX X Y`, and `t MODE X Y STATE` records separated by newlines. Nintendo positional button names: Android's bottom BUTTON_A becomes B; right BUTTON_B becomes A. Start/Select are PLUS/MINUS; L2/R2 are ZL/ZR. Stick axes are -1..1, down is positive Y; touch is 0..1, state 1 down / 2 move / 0 up. Android sends a complete state immediately on input events and heartbeats every 250ms. A bounded 64-event queue preserves short button taps; overload discards the backlog and sends the newest full state to avoid stuck controls.

Video uses independent sockets so frame transfers cannot block input delivery. Pulling only the newest frame prevents accumulating a video backlog. TCP_NODELAY is enabled at both ends. This avoids HTTP connection/request overhead but is not a measured latency guarantee. A control connection with no input/heartbeat for two seconds closes and releases its player, virtual keys, cloud pad, DSU connection and screen touch. Closing control invalidates video sessions; invalid code/token, unknown message types, oversize messages and missing heartbeats close the connection. At most 24 sockets are admitted.

Protocol regression tests (JDK 17+):

```sh
mkdir -p build/native-pad-tests
javac --release 17 -d build/native-pad-tests src/wiiuu/net/NativeGamepadServer.java src/wiiuu/net/SharedGamepadPort.java test/wiiuu/net/NativeGamepadServerTest.java test/wiiuu/net/SharedGamepadPortTest.java
java -cp build/native-pad-tests wiiuu.net.NativeGamepadServerTest
java -cp build/native-pad-tests wiiuu.net.SharedGamepadPortTest
```
