# Changelog

What changed in each WII-UU release, newest first. WII-UU shows these notes after an update,
in Settings > General > What's new, and before installing an update.

## 3.0.1 (2026-12-28)
- Linux: discs are mounted by themselves when you put them in while WII-UU runs. A disc put in during a game waits until the game ends.

## 3.0.0 (2026-12-28)
- Claude is back: a new opening plays once for each user after you install 3.0.0 or update to it. Any button skips it. Reset it in Settings > Developer to see it again.
- Give the user picker, DVD Reader, plugin apps, Xbox Cloud Gaming and the Wi-Fi picker the menu's own look, in every theme.
- Fix labels overlapping in the dock with many apps, and in the Xbox game list.
- Give CrossMatcha its matcha background, a new icon and a clearer game list.

## 2.2.6 (2026-12-19)
- Add YouTube TV mode to the WII-UU home screen.
- Use the modern YouTube TV profile by default and offer a PS4 compatibility option.
- Hold HOME and rotate the right stick to adjust volume in games and plugins, with a TV overlay.
- Apply volume inside YouTube TV, Xbox Cloud Gaming and Choccy Milk, with an overlay in the active player.
- Set up portable Node.js and npm automatically when installing the shared plugin runtime.
- Add Sleep to the Power menu with display power-off and controller or GamePad wake.
- Add a DVD Reader plugin for DVD-Video, data disc ROMs and direct PlayStation 2 disc playback.
- Add standalone Disc Creator for custom game DVDs with collection notes, intros, cover art and audio or MIDI themes.

## 2.2.5 (2026-12-10)
- Android QOL

## 2.2.4 (2026-12-03)
**Android GamePad and updates**
- Add a native Android remote GamePad with physical controller and touch input, second-screen video, and a TV presentation on supported secondary displays.
- Add the paired WGP1 LAN transport with separate persistent TCP input/video sockets, latest-frame delivery, bounded messages and automatic controller release on disconnect/timeout.
- Add in-app APK update checks, checksum/package/signing-key verification and Android's installation flow.
- Build three-ABI APKs in the Android Actions workflow; publish the update channel from the default branch when a persistent signing key is configured. See android/README.md for setup and protocol details.

**Recomp mode / native ports**
- Automatically detect compatible ROMs using the native recomp catalog, verify ROM revisions and release checksums, and download and set up supported native ports. Normalize N64 ROM byte order and support SHA-1 and SHA-256 matching, including catalog-defined regional revisions.
- Add a controller-, keyboard- and mouse-friendly native port selector directly in the WII-UU menu. Prefer Lighthouse when compatible; choose another supported port or the normal emulator instead. Recomp mode can be disabled in Playing settings.
- Support Lighthouse setup with compatible regional ROMs and catalog-defined GameBanana mods, including asset archives in ZIP, 7z and RAR formats.
- Validate required native mod payloads and repair incomplete installations, including missing native DLLs. Fall back to the emulator when native setup is unavailable.

**CrossMatcha and Xbox Cloud Gaming**
- Give CrossMatcha its own matcha-themed interface, loading identity and matching website, and add live catalog search with a clear button and result count.
- Add a persistent controller keyboard-binding editor in standalone CrossMatcha. Apply bindings to the native stream, restrict input to the player window and clear held keys on focus loss.
- Make the configured WII-UU keyboard and mouse controller bindings work with native RTC gameplay, not just the Chromium player.
- Show a centered "Powered by CrossMatcha" credit on WII-UU's Xbox Cloud loading screen and animate it beneath the Wii-UU logo during the pre-game cinematic.

**Distribution and testing**
- Fix release archive support for CrossMatcha.jar.
- Add regression coverage for native port selection, ROM matching, archive extraction, incomplete mod repair and the cloud loading-to-intro credit handover.

## 2.2.3 (2026-12-01)
- Add CrossMatcha as a standalone Java-native Xbox Cloud Gaming app with shared WII-UU UI library, native RTC runtime, its own JAR, site page and launcher.
- Allow native-only Xbox backend installation without downloading Chromium.

## 2.2.2 (2026-11-17)
- Improve native RTC performance
- Removed the bottom bar

## 2.2.1 (2026-11-17)
**Bug fixes**
- Fixed unexpected frame protocol byte in choccy
- Fixed DS Online

## 2.2.0 (2026-11-26)
**Xbox Cloud Gaming (experimental)**
- Add an optional Java-native WebRTC player using JNI/libwebrtc, with native video/audio and direct WII-UU controller-manager mappings. Select RTC: Native (beta) in the Xbox library; Chromium remains the default and can be selected as a fallback.
- Run the native player in a separate Swing window inside the existing WII-UU JVM, without a browser, Python player or second JVM for media playback. Reuse existing Microsoft authentication, saved accounts, favorites and Node-based session signaling.
- Bundle the Java module, dependencies and native libraries for Linux x64/ARM64, macOS Intel/Apple Silicon and Windows x64 in wiiuu.jar. Verify and extract only the matching platform runtime into a local cache; no Maven or manual JAR installation is required on client devices.
- The native prototype requests H.264/Opus at 720p/30 and supports mapped controller input. Native keyboard/mouse input, rumble and hardware-decoder tuning remain future work. Live Xbox sessions, Raspberry Pi performance and native audio still require hardware testing. The existing Xbox runtime installation is still required for login and Chromium fallback; failed native sessions are not silently retried in Chromium.

**Windows installer**
- Add a PowerShell web installer with the same uninstall, repair, update and disk-space optimization menu as the Unix one-liner: `& ([scriptblock]::Create((irm https://wiiuu.stoppedwumm.net/get.ps1)))` (available after release-site deployment).
- Open the maintenance menu before downloading the release ZIP; optimization and uninstall do not need the full package. Use `-Optimize` to preview eligible staging folders before removal, following the existing 24-hour cleanup policy.
- Respect the configured data drive for release staging and cleanup, preserve user ROMs/settings/saves during optimization, and publish the installer for both stable and beta release channels.

**Bluetooth (experimental, Linux / Raspberry Pi OS)**
- Send and receive selected single-file games between any pair of WII-UU and/or standalone Choccy Milk devices using paired Bluetooth Classic devices, with SHA-256 verification and no overwrite.
- Configure the paired peer's Bluetooth MAC and send/receive actions under Bluetooth games & multiplayer in WII-UU Settings > Games, or the Bluetooth tab in Choccy Milk Settings. Uses authenticated/encrypted RFCOMM with BlueZ and Python 3; no Wi-Fi relay is needed.
- Add two-player local multiplayer via libretro netpacket callbacks over Bluetooth RFCOMM, defaulting to melonDS DS with opt-in support for other netpacket-compatible cores. Peers negotiate core identity, protocol, capabilities and packet size. Either application can host or join either application, including same-app sessions.
- Select Host on one device and Join on the other, then start compatible games on both (host first). Protocol interoperability is covered by simulated-stream tests; actual Bluetooth hardware and DS local wireless gameplay remain unverified. Windows, macOS and Android are not supported by this experimental transport.

**RetroAchievements addition**
- Add a controller-friendly RetroAchievements viewer from the hovered or focused installed game tile (click Achievements or press controller/keyboard Y). Open that game's achievement details and return directly to the library; ROM identification works even when home progress badges are disabled. Show a clear message if no RetroAchievements game matches.
- Retain the account-wide viewer under Settings > Games and User profiles, with paginated game progress, locked/unlocked and hardcore achievements, points, descriptions and unlock dates.
- Add an Add RetroAchievements user action in User profiles to create a separate local WII-UU profile named after an existing RetroAchievements account. Pre-fill only its username, leave credentials blank and keep the current session selected. Switch to the new profile and sign in via its account settings; no external RetroAchievements account is created.

## 2.1.13 (2026-11-25)
**Bugfixes and QOL Updates**
- Activate Choccy Milk in Settings > System > Plugin store and open its full library and emulator UI from the WII-UU dock in the same window, without a second desktop app or browser runtime.
- Add a trusted built-in UI application adapter to the plugin system, reuse the existing controller input and current user profile, and restore the menu when the app closes.
- Fix silent diagnostic upload skips on devices with empty or oversized log files, send the first report after enrollment, and show upload success, rate limits and failures in Settings.

## 2.1.12 (2026-11-25)
**Xbox Cloud Gaming**
- Prevent Chromium system keyring password prompts on Raspberry Pi OS, Debian and other Linux systems using the isolated Xbox browser profile without changing other browsers or the system keyring.
- Pin and unpin Xbox Cloud Gaming favorites directly on the WII-UU home screen with controller X or the catalog star controls; existing favorites migrate automatically.
- Cache favorite cover artwork locally, preserve favorites across restarts in each user profile, and remove cached art when a pin is deleted.
- Launch pinned games directly using saved title IDs without loading the Xbox catalog; Xbox authentication and entitlement requirements still apply.
- Unpin games directly from Home using controller or keyboard X, even offline or when a game is no longer available.
- Automatically mute WII-UU menu music when an Xbox stream launches and restore the previous music policy when it ends or fails.

**Keyboard and mouse**
- Play controller-only Xbox Cloud games with an opt-in keyboard and mouse adapter that emulates an Xbox controller alongside physical controllers in available player slots.
- Toggle the adapter with F8, click the game to capture the mouse, and press Escape to release it; held inputs reset on focus loss.
- Customize keyboard and mouse button assignments under Settings > GamePad & players > Xbox keyboard / mouse mapper, including movement controls, unassigned inputs and reset to defaults.
- Adjust mouse sensitivity from 10% to 300%; saved bindings apply on the next stream launch.

**Diagnostics**
- Add a controller-friendly Upload logs now action in Settings > System > Diagnostics, with existing consent checks, enrollment, upload scheduling and server rate limits preserved.

## 2.1.11 (2026-11-23)
- Fix Xbox Cloud Gaming search so controller navigation uses the on-screen keyboard without moving the game selection behind it.
- Close the portable Chrome for Testing player automatically when Xbox ends a cloud gaming session.
- Prevent delayed terminal responses from an older Xbox session from closing a newly started game.
- Hide Chrome for Testing's development infobar in the isolated Xbox player.
- Enable Xbox game-stream audio automatically by default, with a controller-selectable Audio autoplay toggle in the native game catalog.
- Include the existing WII-UU controller-manager mappings and player assignments, native Xbox GamePad TV display, and WebRTC connection fixes from the development branch.

## 2.1.10 (2026-11-23)
- Fix Xbox Cloud Gaming remaining on the Microsoft pairing-code screen after successful device authorization.
- Complete Microsoft sign-in immediately upon receiving the user token, without waiting for unrelated Xbox Cloud Gaming entitlement or xHome token requests.
- Avoid requiring an Xbox Home streaming grant to access cloud titles; request xCloud grants directly with paid-to-free offering fallback.
- Replace the misleading pre-login "Refresh games" action with "I've signed in" and check authentication progress automatically every few seconds.
- Refresh the bundled authentication service when WII-UU is updated without reinstalling Chromium or erasing user authentication tokens.

## 2.1.9 (2026-11-22)
- Replace the floating Xbox Cloud Swing window with a full-screen WII-UU-native, theme-aware TV/GamePad view.
- Present Microsoft device-code authorization, a searchable catalog and cloud-game tiles with WII-UU's existing rounded-card palette, fonts and controller sounds.
- Add D-pad/stick and A/B navigation, L/R pagination, controller-operated on-screen search keyboard, pointer/touch selection and keyboard search.
- Retain the isolated Chromium/WebRTC player and local Xbox authentication backend; no credentials are exposed to the UI renderer.

## 2.1.8 (2026-11-22)
- Replace Greenlight with a native WII-UU Xbox Cloud Gaming login and game-selection screen.
- Use Microsoft device-code authentication (microsoft.com/link) through an isolated localhost-only Xbox protocol helper; do not expose Microsoft grants to the browser.
- Offer native searchable Xbox Cloud Gaming titles, with an on-demand portable Chrome for Testing WebRTC player and bundled Switch controller mapping.
- Support official Linux AArch64/x86-64, macOS Apple Silicon/Intel and Windows x64 Chrome packages.
- Download player dependencies only on explicit installation, isolate browser profiles, and maintain local WebRTC signaling with testable offline components.
- Streaming depends on upstream Xbox service grants and has not been validated against a live Microsoft account.

## 2.1.7 (2026-11-22)
- Replace OpenXCloud with Greenlight as the Xbox Cloud Gaming companion, keeping existing plugin dock activation.
- Support Linux AArch64 and x86-64 via the Flathub Greenlight Flatpak, installed or updated in the user's Flatpak scope.
- Download and verify official Greenlight universal macOS DMG and Windows x64 portable ZIP releases using SHA-256; extract without running installers.
- Preserve controller routing, provide clear per-platform installation status, discard obsolete OpenXCloud launch flags, and retain safe download timeouts and rollback.
- Keep prior OpenXCloud files untouched while migrating to Greenlight-specific executable settings.

## 2.1.6 (2026-11-22)
- Download and update OpenXCloud directly from official GitHub Releases in the WII-UU plugin store.
- Select platform-native macOS Apple Silicon, Windows x64 portable ZIP and Linux amd64 Debian packages; verify GitHub SHA-256 digests before extraction.
- Keep native dependencies together, reject ZIP path traversal and archive size overruns, and install under the WII-UU data directory with rollback on failure.
- Preserve the custom executable chooser, low-latency settings and native launch; Linux extracts the Debian package without privilege escalation or running package scripts.

## 2.1.5 (2026-11-22)
- Add Xbox Cloud Gaming to the WII-UU app store and dock as a native desktop integration.
- Launch the OpenXCloud Rust/WebRTC client directly, without a browser or Electron runtime.
- Auto-detect installed executables, support custom executable paths and choose low-latency presentation.
- Keep Microsoft account sign-in and stream decoding entirely inside the native companion app.
- Replace the pre-launch native Swing user-choice dialog with a full-window WII-UU profile selection screen.
- Use left/right and up/down to navigate users and Quit, A to enter, B/Home to leave, or mouse/keyboard.
- On Linux, reuse the physical controller reader when moving from the login screen into the main menu; don't load account-bound libraries or show the intro until a user is chosen.
- Preserve explicit CLI user selection and require a new choice after sign-out; cancelling never silently resumes the previous profile.

## 2.1.4 (2026-11-21)
- Add opt-in WII-UU diagnostics: click the welcome-guide logo ten times, enter a four-digit PIN and accept a clear disclaimer.
- Upload redacted, size-limited log batches to the archive over HTTPS every 15 minutes only while consent remains active.
- Add a protected archive diagnostics dashboard with a generated admin account, per-device report search by PIN and 30-day retention.
- Allow users to stop sharing and request deletion of archived reports in Settings > System; never treat the four-digit PIN as an authentication credential.

## 2.1.3 (2026-11-20)
- Add multiple local user profiles with a user chooser at startup and profile management under Settings > System.
- Separate users' WII-UU preferences, RetroAchievements/OpenBased accounts, plugin browser data and Choccy Milk saves.
- Keep ROMs, installed emulators and device-level configuration shared, and preserve existing data as the default user.
- Restart user-specific services on profile switch; add cross-platform profile isolation and migration regression tests.
- Add **Sign Out & Shut Down** to the console Power menu and user-profile settings; the next boot shows the user chooser again, even with only one profile.

## 2.1.2 (2026-11-20)
- Add a cross-platform Developer UI test for the Linux-native network picker, with sample Wi-Fi networks and a working mock password flow.
- Keep preview mode strictly offline: it never calls NetworkManager, joins a network, or changes host settings.
- Support mouse, keyboard and gamepad navigation in the simulated picker.
- Include the Linux native Wi-Fi picker and the USB demo backup, restore, and factory-reset actions in this stable release.

## 2.1.1 (2026-11-20)
- Add a controller-friendly native ROMSFUN plugin with catalog browsing, game details, version selection and downloadable files.
- Add native text fields and free-text ROMSFUN search in the general JavaScript plugin API.
- Add per-plugin logging, HTTP response diagnostics and browser-style request headers.
- Add an isolated Electron browser authentication window for interactive website access, without exporting cookies or challenge tokens to native plugins.
- Improve HTTP 403 reporting and provide an option to open ROMSFUN in a browser.

## 2.1.0 (2026-11-20)
- Add JavaScript native apps with NPlugin, panel views, image entries, NButton callbacks, awaited fetch and cancellable downloads, drawn directly in the WII-UU menu.
- Add a source-bundled JavaScript plugin store in Settings > System, with persistent activation and apps in the bottom bar.
- Add isolated Electron browser windows with fluent site, navigation restriction and download-directory APIs.
- Install or repair the pinned browser runtime from Settings using Node.js/npm; keep per-plugin website data across launches.

## 2.0.9 (2026-11-19)
- Browse the release archive from Settings > System > Updates, with channel filters, pagination, build details, release notes and verified installation of exact builds.
- Allow deliberate archive downgrades/reinstalls after confirmation, and follow the selected build's update channel.
- Add an explicit stable-promotion workflow for the current default-branch commit.
- Introduce a single release target, automatically numbered beta builds with CI attempt/commit metadata, and semantic version ordering.
- Separate stable and beta updates, add an update-channel selector, and publish stable builds only from explicit version tags.
- Include a dependency-free Node.js release archive on port 8081, immutable checksum-verified releases, channel feeds and optional GitHub Actions uploads.
- Add built-in themed Swing buttons, form controls, cards and layouts to the UI library, and use them in Choccy Milk Settings.
- Expand the standalone UI library to 1.1.0 with theme scripting, light/dark menu palettes, backgrounds, shadows, vector icons, font caching and text layout.
- Export the animated mascot and audio spectrum visualizer with configurable branding, audio input and clocks.
- Share Choccy Milk's Cocoa/Milk painting, window icons and configurable intro animation with other Java desktop apps.
- Use the shared components in WII-UU and Choccy Milk; improve clipping and text fitting for small labels.

## 2.0.7 (2026-11-18)
- Add adjusted widescreen and HD rendering with sharpening to Nintendo 64 games in Choccy Milk on Windows and Linux.
- Improve Nintendo 64 audio with windowed-sinc resampling to 48 kHz.

## 2.0.6 (2026-11-17)
- Show a waiting message instead of a local GamePad QR code while the Cloudflare internet relay starts.
- Switch the GamePad pairing QR and link to the public relay address when the tunnel is ready.

## 2.0.5 (2026-11-16)
- Port the desktop console menu, game library and Settings layout to the web demo.

## 2.0.3 (2026-11-16)
- Add a browser preview of WII-UU and Choccy Milk, with Game Boy emulation in WebAssembly and a web port of the shared UI library.

## 2.0.2 (2026-11-16)
- Add a manual historical-version archive builder with source snapshots, release packages, build logs, and checksums.

## 2.0.1 (2026-11-16)
- Check that every pull request increases the WII-UU version and post a review when the version needs to change.

## 2.0.0 (2026-11-16)
- Run a fullscreen factory self-test after OEM provisioning. Review the check results, storage and game counts, then select Power off.
- Keep customer setup scheduled until the setup guide is completed or dismissed, even if startup is interrupted.
- The OEM Creator requires a WII-UU package with factory self-test support. Use the matching Creator and release package for new deployments.

## 1.14.13 (2026-11-16)
- Remove the OEM Creator's minimum lengths for administrator passwords and deployment unlock passphrases. Administrator passwords can now contain colons.

## 1.14.12 (2026-11-16)
- Add an OEM Creator with editable console defaults and bundled games, themes, and system files.
- Provision one console or a CSV-listed fleet over SSH. Verify the new administrator before removing the original login.
- Add Wi-Fi and Ethernet setup to the first-run guide and document OEM provisioning on the support site.
- Add an opt-in local HTTP API for WII-UU and standalone Choccy Milk. List and launch games, check playback, stop games, and rescan the library.
- Add Linux OEM console mode for booting directly into fullscreen WII-UU.

## 1.14.11 (2026-11-09)
- Add a shared drag-and-drop GamePad layout editor on desktop and phone. Move and resize
  buttons, D-pads, joysticks, and gesture sliders, then customize their labels and bindings.
- Improve racing D-pad steering so diagonal thumb movement is less likely to drop left or right.

## 1.14.10 (2026-11-09)
- Play a one-minute mascot cutscene in the main window during migration. It loops while the transfer runs and
  can be skipped when the transfer finishes. Preview it in Developer settings.
- Show migration captions on the phone GamePad and enable Skip when the transfer is complete.

## 1.14.9 (2026-11-08)
- Publish the standalone WII-UU UI Library 1.0.0 with API documentation and a Swing example.
- Add website support articles for installation, storage migration, GamePad setup and Choccy Milk.

## 1.14.8 (2026-11-08)
- Animate the WII-UU mascot during migration and preview the animation from Developer settings.

## 1.14.7 (2026-11-08)
- Skip custom ROM folders during storage relocation and network migration. Local moves keep
  the original paths. Receiving computers can configure their own folders.
- Give receiving computers their own peer identity and skip cached native cores and peer
  credentials during network migration. Local storage moves preserve them.

## 1.14.6 (2026-11-08)
- Add drive relocation and local-network data migration under System settings, with an animated transfer dialog.
- Stage installations and upgrades on the selected data drive and clean up stale staging there.
- Slim the installer ZIP and fetch the platform-specific relay helper when needed.

## 1.14.5 (2026-11-08)
- Add an installer maintenance menu for uninstall, repair, update, and stale staging cleanup.
- Remove temporary ZIP copies after extraction and clean up failed upgrade staging directories.

## 1.14.4 (2026-11-08)
- Add a GamePad layout editor for named two-thumb layouts. Customize gesture labels,
  button bindings and hold or tap behavior, and save layouts on the GamePad device.

## 1.14.3 (2026-11-08)
- Add a two-thumb Mario Kart DS GamePad layout with steering, acceleration, drift and item
  gestures, plus Start and Select. Switch between racing and standard controls during play.
- Reduce split DS streaming overhead by encoding each screen at the core resolution and
  choosing the newest available frame. Preserve optional frame blending on the main screen.
- Refresh the installed GamePad web app automatically when the host serves a different build.

## 1.14.2 (2026-11-06)
- Switch WII-UU into Choccy Milk's game view as soon as the helper starts, restore the window
  if minimized, and show startup progress while waiting for the first picture.
- Run melonDS DS on an ordinary JVM thread instead of the special coroutine-stack workaround
  used by other cores. Add native macOS/Linux frame-path regression coverage on Java 27.
- Surface core loading, game loading, audio initialization and video startup phases in the game
  view and core log. A delayed first picture reports the current phase and the core-log path.
- Report malformed or failed frame streams and stop their helper instead of silently leaving
  a live process with no picture. Startup messages remain compatible with linked WII-UUs.

## 1.14.1 (2026-11-06)
- **Core manager in both apps:** standalone Choccy Milk Settings → Cores, or WII-UU Settings →
  Games → Choccy Milk cores. Choose a core per console, see installed cores and their paths,
  download/reinstall catalogue cores, or return to Automatic.
- Core preferences are shared, persist across restarts, and apply to the next game.
  Explicit selections take priority over automatic picture-driven choices. Missing selected
  cores can download automatically; a failed download does not silently choose another core.
- DS online mode still requires melonDS DS. Download operations run in the background and
  ask you to stop the current game first. Downloads use the native player's architecture,
  keep game saves and BIOS files, and reject unexpected archive contents.

## 1.14.0 (2026-11-06)
- **Standalone Choccy Milk Settings:** open Choccy Milk → Settings or press F1, including during
  a game. Configure keyboard bindings and emulator shortcuts, theme/startup animation,
  game and BIOS folders, and per-console upscaling, frame blending and widescreen.
- Capture keys, unbind actions, restore defaults, and reject conflicting assignments.
  Keyboard and stylus inputs release when Settings opens or the app loses focus.
- **DS online (WFC) settings in both apps:** enable melonDS DS indirect networking and use its
  default replacement service or a custom IPv4 DNS. Configure a stable profile name;
  deriving the MAC from it is optional and existing firmware identities remain unchanged.
- Online DS games require the melonDS DS core. They run on this computer so its profile and
  network settings apply. Restart the game after changing online settings. Compatibility,
  friend-code setup and any SSL patches depend on the game and replacement service.
- Standalone Choccy Milk now supports DS stylus clicks and dragging in the lower screen.
  WFC is distinct from DS local wireless / Download Play and general rollback netplay.

## 1.13.3 (2026-11-06)
- Click the GamePad QR code or pairing link to open it in the default web browser, in both
  the pairing overlay and the setup guide. Works with LAN and relay addresses, preserving
  the pairing code and relay session link. A hand cursor marks clickable areas.

## 1.13.2 (2026-11-06)
- **Restricted Wi-Fi relay:** Settings → GamePad & players → Start internet relay creates a
  temporary HTTPS GamePad address and pairing QR, even when Wi-Fi isolates devices or the
  phone uses mobile data. Stop the relay to close the internet link and restore the LAN QR.
- Bundle cloudflared 2026.10.7 for Windows, macOS and Linux. The wrapper verifies and extracts
  the matching executable, uses an isolated loopback origin, and stops it when WII-UU closes.
  No separate download, Cloudflare login or inbound port forwarding is needed.
- Relay access uses a fresh secret per session plus normal GamePad pairing. Peer transfers,
  setup forms and OpenBased account changes remain local. Frames and sound use HTTP polling.

## 1.13.1 (2026-11-06)
- **Choccy Milk DS dual screens:** the upper screen stays in WII-UU's main window;
  choose **Show touch screen** on the phone GamePad for the lower screen, with stylus taps
  and dragging. Choccy's split-screen setting is independent of RetroArch's virtual display.
- Stream game frames directly, including when playing on a linked computer. During startup
  or a frame gap, show a waiting image or retain the last game frame instead of capturing
  another desktop window. Release the stylus when the GamePad disconnects.
- **Install GitHub Actions builds** from Settings → System: open the builds page, choose a
  downloaded build ZIP, then confirm installation. Supports current artifacts and older
  nested ZIPs. On Windows, new artifacts extract once; double-click `install.bat`.
- Windows updates restart the installed application and handle quoted paths correctly.
- **BETA** appears at the top only in development builds. Published release builds, including
  1.13.1, have no beta badge. The build channel travels with the installed JAR.

## 1.13.0 (2026-10-15)
- **WII-UU for Android** (`WII-UU-Android.apk` on the website): the Wii U menu and Choccy Milk on
  Android handhelds and phones, Android 8 or newer. The same folders as on a computer
  (`WiiUU/roms/<console>`, saves and save states in `WiiUU/saves`), so games and saves copy over as
  they are.
- On Android: NES, SNES, Game Boy, GBA, Master System, Mega Drive and PlayStation; DS, N64 and
  Saturn experimental. Cores download from the libretro buildbot when a console is first played.
- Android controls: the handheld's buttons by position, several controllers, touch controls on a
  phone. Back, Home or Select + Start opens the menu: save states (10 slots), quit.
- Choccy Milk's libretro host is written in C for Android (each game in a process of its own,
  sound with AAudio). It's built without Gradle by `android/build-android.sh`, and tested on Linux
  with real cores: picture, sound, buttons, save states and game saves.

## 1.12.0 (2026-10-15)
- Choccy Milk picture: **Rounded 2x / 4x (xBR)** for pixel art. It follows each edge at its angle,
  so curves and slopes come out round instead of stair-stepped (4x wants a fast computer).
- **CRT TV** for every console: scanlines, a little softness along each line and the colour
  stripes of an old TV.
- **Blend frames** per console: each frame half and half with the one before. Sprites that NES,
  Game Boy and Game Boy Advance games flicker for see-through effects look as they did on the
  screens of the time.
- These run on all cores of the computer showing the game, so with Share the work the computer at
  the TV puts its otherwise idle power into the picture while the other one runs the game.

## 1.11.1 (2026-10-15)
- Share the work: **see where a game plays.** The banner at the start of a Choccy Milk game names the
  computer and its score ("on Desktop (9/10)"). The phone's HOME menu shows it while playing, with
  how fast the game runs there ("Playing on Desktop · 9/10 · Superb · running at 100%"). Settings >
  Share the work shows where the last game played and how fast.

## 1.11.0 (2026-10-15)
- **Share the work** (Settings > Games > Share the work): a faster linked WII-UU can run a Choccy
  Milk game while the one at the TV shows it. One console can't be emulated by two computers at once
  (every frame needs the one before it), so the work is split where it can be: the fast one runs the
  console (the core, the sound, save states, achievements), the one at the TV shows the picture (with
  its own upscaling), plays the sound and reads the controllers.
- Frames travel compressed and lossless, only what changed (about 2 Mbit/s for an NES game), over
  TCP 26781. A game that only this WII-UU has is copied there first, and its saves go there before
  and come back after.
- **Efficiency score** for each computer and console, 1 to 10: 1 is horrible, 10 is *holy shit, this
  will run GTA 6*. It comes from a quick processor test, then the real speeds of the games played
  there, plus the ping and the network's room for the picture for another computer. With *Play on
  the best computer* on, a game starts on a linked WII-UU that scores 6 or more and at least 2
  points better than this one, and plays here if that fails.
- Choccy Milk reports how fast it runs (the score learns from it). Its sound can go out with the
  frames instead of to its own speakers.
- The installers open TCP 26781 too (Windows firewall rule; the Linux firewall hint names it).

## 1.10.5 (2026-10-15)
- Other WII-UUs: **pick which consoles' games are copied** (Settings > Other WII-UUs > the linked
  one > Which consoles). Each console shows its emulator and how many games the other WII-UU has
  for it, with All on / All off. Handy for a Raspberry Pi that should only get the games it can
  run. Turning a console off stops copying its games, also in the middle of a round, and deletes
  nothing.

## 1.10.4 (2026-10-13)
- Videos (OpenBased, Reactions): **HOME stops the video** and goes back to the menu, also on a
  controller plugged into the computer. Before, there was no way out of mpv with just a controller.
  The position is saved as always, so it continues where you stopped. On a Mac, controllers now
  work in the video player too.

## 1.10.3 (2026-10-13)
- Controllers plugged into the PC keep working when unplugged and plugged in again. Before, a
  replugged controller could stop after a press or two: it comes back on the same device node, and
  each connection now has an id of its own, so the old connection ending can't take the new one with
  it. A controller is also picked up faster (twice a second), tried again when it can't be opened
  the moment it appears (while its permissions are still being set), and the menu's own controller
  reader leaves new ones to WII-UU's helper instead of racing it. On a Mac a replugged controller
  can't be mistaken for the one before it.

## 1.10.2 (2026-10-13)
- OpenBased: Sign out revokes WII-UU's token on the server when it was linked with a code (OpenBased's
  new DELETE /api/v1/tokens/current), so there's nothing left to clean up on the API tokens page.
  Servers from before that say so and point you there.

## 1.10.1 (2026-10-13)
- OpenBased: **Link with a code** (Settings > OpenBased, or on the phone). WII-UU shows a code, you
  approve it in OpenBased's web app (the phone's Approve on OpenBased button opens the page), and
  that's it: no more adding WII-UU to OpenBased's application.yml, and a new IP address doesn't
  break anything. WII-UU's token is called "WII-UU on (computer name)" on OpenBased's API tokens
  page, where it can be revoked. Older servers can still sign in with OpenBased's page.
- The cinema takes stories, backdrops, genres and your progress straight from OpenBased's lists
  when the server sends them, so browsing no longer asks for every title separately.
- A Recently added row in the cinema, newest first.

## 1.10.0 (2026-10-12)
Everything new since 1.9, in one place (the 1.9.x notes below have the details).

**Choccy Milk, WII-UU's own game player**
- Games play inside WII-UU's window with libretro cores: no second window, no RetroArch needed,
  and no Java of your own either (it downloads its cores, and Java 25 once, by itself).
  *Settings > Games > Play with Choccy Milk* switches it on for every console it has cores for.
- A program of its own too (`choccymilk`, or ChoccyMilk.jar from the website), with its own look
  (Cocoa in dark mode, Milk in light mode), a start animation and its own icon. WII-UU and Choccy
  Milk share one engine library, and their settings, games, saves and cores.
- N64 with the software renderer, fast enough for a Raspberry Pi 5; if the recompiler crashes it
  switches to the interpreter by itself and says how to fix it (kernel8.img). Native on Apple
  Silicon even when WII-UU runs through Rosetta.
- Sound at the right pitch (resampled to 48 kHz), frames skipped instead of crackling when the
  computer can't keep up, and the GamePad shows the game's own picture at up to 60 frames a second.
- Save states (F2 / F4, ten slots with F6 / F7, and buttons on the phone), and the game's own saves
  (like Super Mario 64's stars) written within a second of saving.
- RetroAchievements unlock while you play (softcore), with a trophy card on the TV and a notice on
  the phones; ROM versions RetroAchievements doesn't support are named as such.
- Upscaling per console (Scale2x / Scale3x for pixel art, Smooth, PlayStation 3D at 2x / 4x) and
  widescreen (PlayStation 3D games and the Mega Drive really widen, other consoles stretch).

**Controllers, players and several WII-UUs**
- USB and Bluetooth controllers are players of their own, like phones: on Linux and Raspberry Pi as
  virtual Xbox 360 controllers every emulator is set up for, on a Mac in the menu and in Choccy Milk.
  They steer the menu too, and can be remapped button for button.
- Pick your player number on the phone (tap P1), or set the order on the TV (*Player order*).
- Several WII-UUs on one network link up with a pairing code: send the controllers plugged into one
  to the other (a Raspberry Pi's USB pad playing on your MacBook), keep Choccy Milk's saves in sync,
  and copy the games one has and the other doesn't.
- The phone says when WII-UU isn't running (and why), and reconnects by itself; sign in to accounts
  by typing on the phone instead of the TV.

**Watching**
- OpenBased: your own movies and series from an OpenBased media server, signed in with OpenBased's
  own sign-in page, continuing where you stopped, with the GamePad as remote. Its channel is a
  cinema now: dim lights, the focused title's backdrop and story on top, rows of Continue
  watching, Series and Movies below, and seasons and episodes for each series.
- Reaction mode: the WII-UU-Reactions editor makes video packs where WII-UU reacts on a timeline,
  played in the Reactions channel with WII-UU saying each reaction on the GamePad.

**Achievements and covers**
- RetroAchievements progress on every game's tile, found by the ROM's hash; after playing, WII-UU
  says what you unlocked. RetroArch mode signs RetroArch in too, with an optional hardcore mode.
- Covers found online for games without one (libretro thumbnails, or ScreenScraper with an account).

**The menu**
- Settings drawn on the TV, for the phone, controllers, keyboard and mouse, with an on-screen
  keyboard and a file browser.
- Themes in WII-UU's own theme language (.wtheme files that redraw the menu as you save them), and
  seven that come with it: Sunset, Choccy Milk, Midnight Arcade, Game Boy, Famicom, Ocean and Paper.
- A setup guide for the first start, opened by an intro on its own beat, with a live controller
  test; WII-UU itself, a googly-eyed helper, walks you through it out loud and keeps you company in
  the menu.
- Menu music: more tunes, each also as a WII-UU, Future House and Color House remix, the non-stop
  Extended Mix, a music visualizer (V), and your own music files.
- When nobody plays, WII-UU does: Tetris and Pong (and cheats when it's losing, if you don't catch
  it), the free ROM website, online shopping, decorating the menu, fan mail, late-night reading and
  making music. Plus a hidden Developer tab, a boss fight and a secret code.
- On Linux and Raspberry Pi the menu is drawn with the graphics chip when there's a driver for one.

**Emulators**
- Split DS / 3DS screens: the top screen on the TV, the touch screen on the phone (Linux, and
  Windows with a virtual display).
- RetroArch: the phones' controller layout set up for it, the Snap version understood, borderless
  full screen, and nothing WII-UU sets for a game left behind in RetroArch's own settings; N64
  switches to the software renderer or the interpreter by itself where OpenGL or the recompiler fail.
- Mupen64Plus: the phone's buttons laid out right, GLideN64, OpenGL ES on the Raspberry Pi, and the
  picture filling the screen.
- Mac: the computer's sound and the menu music on the phone, the phone making the menu music
  itself; Windows: WII-UU's logo on its shortcuts and taskbar button.
- What's new: these notes in WII-UU after an update, in Settings and with `wiiuu --changelog`.

## 1.9.90 (2026-10-12)
- OpenBased is a cinema now: its home tile is dark with film-strip edges and a gold marquee name,
  and opening it dims the lights (the menu music fades) into a streaming-style screen. The focused
  title fills the top with its backdrop, story, year, length and genres, and Play or Resume with
  the time left; below are rows of Continue watching, Series, Movies and More. A series opens to
  its seasons and episodes, at the one you're on.
- Controllers plugged into a Mac are players of their own too, in the menu and in Choccy Milk games
  (Xbox, PlayStation, Switch Pro and MFi controllers, through Apple's GameController framework),
  with remapping, the player order and sending them to another WII-UU. Other emulators keep reading
  them themselves.
- Linked WII-UUs can copy each other's games: Copy its games (Settings > GamePad & players > Other
  WII-UUs > the WII-UU) copies the games the other one has and this one doesn't, resuming big
  copies where they stopped and pausing while a game runs. Nothing is replaced or deleted.

## 1.9.89 (2026-10-12)
- Choccy Milk upscaling, per console (Settings > Games > Choccy Milk picture; U in the Choccy Milk
  app): Scale2x / Scale3x pixel-art upscaling for the 2D consoles, Smooth for all, and for the
  PlayStation the 3D drawn at 2x / 4x by Beetle PSX itself.
- Widescreen (W in the app): PlayStation 3D games really widen (the widescreen hack), the Mega Drive
  shows more of each level (Genesis Plus GX Wide), and other consoles are stretched to 16:9.
- Choccy Milk no longer picks a bsnes core for the Super Nintendo (it would crash: its coroutine
  stacks are too small for Choccy Milk's calls); it gets Snes9x instead.

## 1.9.88 (2026-10-12)
- Remap a controller button for button: Settings > GamePad & players > Controller buttons. Pick a
  GamePad button and press the controller's button that should be it; the two swap, so nothing
  gets lost. Extra buttons (back paddles...) can be added too. The layout works everywhere the
  controller plays (menu, Choccy Milk, every emulator, another WII-UU it's sent to) and is kept for
  that kind of controller. Back to the standard layout undoes it.

## 1.9.87 (2026-10-12)
- Several WII-UUs on one network work together: Settings > GamePad & players > Other WII-UUs
  lists the ones nearby. Link two once with the other one's pairing code, then:
  - Send my controllers there: controllers plugged into this WII-UU play on the other one, each
    as a player of its own (a Raspberry Pi's USB controller playing Choccy Milk on your MacBook).
  - Sync saves: Choccy Milk's saves and save states stay the same on both. The newer copy wins,
    the one it replaces is kept in saves/.backup, and nothing syncs while a game runs.
- Linked WII-UUs use a key of their own for each other; the pairing code is only needed to link.
  WII-UUs find each other on UDP port 26780 (the Windows installer allows it on private networks).

## 1.9.86 (2026-10-12)
- RetroAchievements: a ROM that is a version of a game RetroAchievements doesn't support (Super
  Mario 64's European or Japanese release, for example: only the USA one works) no longer shows
  "Unsupported Game Version" as an achievement you unlocked after a few seconds. Choccy Milk now
  says "Achievements off: unsupported version of ..." when the game starts, and the game's tile in
  the menu says "Wrong version" instead of a 0/114 that could never go up. The game's Supported
  Game Files page on retroachievements.org lists the ROMs that work.
- RetroAchievements' other made-up warning achievements (like "Warning: Unknown Emulator", which
  is about hardcore mode) don't pop up as unlocks either.

## 1.9.85 (2026-10-12)
- Choccy Milk has its own look: Cocoa in dark mode and Milk in light mode (T switches, and it's
  remembered), with a chocolate band dripping across the top, the glass of chocolate milk as its
  logo, panels and chocolate "pills" for the chosen console and game, consoles as coloured drops,
  and rounded type when the computer has some.
- Choccy Milk starts with its own animation: a glass of milk drops in, chocolate syrup pours in and
  gets stirred, a straw lands and the name pops in, then it fades into the game list. Any key,
  click or controller button skips it; --no-intro or choccy.intro=false turns it off.
- Choccy Milk has its own icon (a glass of chocolate milk) for its window, the Dock / taskbar and,
  on Linux, its menu entry.
- WII-UU has a new theme to match: Settings > Look & sound > Theme > Choccy Milk.

## 1.9.84 (2026-10-12)
- Plug in a controller and play (Linux and Raspberry Pi): any USB or Bluetooth controller now
  becomes a player like a phone. It gets the next free player number, shows by name under
  Settings > GamePad & players > Player order (reorder phones and controllers together), and in
  games plays through that player's virtual Xbox 360 controller, the one every emulator is already
  set up for: RetroArch, Choccy Milk, Mupen64Plus, Dolphin, PCSX2, DuckStation and the rest need no
  setting up for it. WII-UU takes the controller over while it runs, so no game sees it twice or as
  the wrong player. Buttons go by position (bottom B, right A, as on the GamePad); triggers, both
  sticks, d-pad, Start / Select and the guide button all work. Settings > GamePad & players >
  Controllers are players turns it off.

## 1.9.83 (2026-10-12)
- Choccy Milk writes the game's own saves (battery saves; N64 EEPROM, SRAM, FlashRAM and Controller
  Pak, like Super Mario 64's stars) within a second of the game saving instead of every 30 seconds,
  and also when it's stopped hard (WII-UU giving up waiting, the system shutting down). A crash or
  a power cut right after saving no longer loses it. The .srm files are RetroArch's format.

## 1.9.82 (2026-10-12)
- Save states in Choccy Milk: F2 saves the game as it is, F4 loads it again, F6 / F7 pick one of 10
  slots (RetroArch's keys). On the phone, *Save state*, *Load state* and the slot are on the GamePad
  screen while a Choccy Milk game runs. The files are RetroArch's names (game.state, game.state1...)
  next to the in-game saves in ~/.wiiuu/saves/<console>. The Choccy Milk app has them too.

## 1.9.81 (2026-10-12)
- RetroAchievements in Choccy Milk: achievements unlock while you play, in WII-UU and in the Choccy
  Milk app. With your RetroAchievements password in Settings > Games > RetroAchievements account,
  Choccy Milk gets a sign-in token (only the token is kept), finds the game by its ROM, and shows how
  many achievements you have; when one unlocks, a trophy card shows on the TV and the phones get a
  notice. Softcore, for NES, SNES, Game Boy (Color / Advance), N64, DS, Master System and Mega Drive.
  Choccy Milk checks the achievements itself, the way rcheevos (RetroArch's achievement library) does.
- Choccy Milk app: F2 signs in to RetroAchievements.

## 1.9.80 (2026-10-12)
- Choccy Milk's sound has the right pitch: it plays at 48 kHz and resamples the core's sound itself.
  Cores use odd rates (32040.5 Hz, 32768 Hz...), which some sound systems rounded instead of
  converting, so everything sounded too high or too low.
- Pick your player number: tap P1 (P2...) at the top of the GamePad. A number another phone has is
  swapped with it. Games read player 1's controller first, so after player 1's phone leaves, the
  next phone can simply become player 1.
- Settings > GamePad & players > *Player order* changes the numbers on the TV (and *Number them 1,
  2, 3... again* closes the gaps). *Phones choose their player* turns the menu on the phone off.

## 1.9.79 (2026-10-12)
- Choccy Milk plays N64 much faster, especially on a Raspberry Pi:
  - the RSP runs high-level (ParaLLEl N64) or recompiled (Mupen64Plus-Next) instead of the slow
    cxd4 interpreter, and the software renderer explicitly uses every processor core;
  - the recompiler is used unless it crashed in Choccy Milk itself (RetroArch's crashes no longer
    count). If it crashes, Choccy Milk switches to the interpreter by itself and, on a Raspberry Pi 5
    with 16 KB memory pages, says how to fix that (kernel=kernel8.img in /boot/firmware/config.txt).
- Choccy Milk's sound: more room (100 ms), and when the game can't keep up, frames are skipped
  (not drawn) so the sound keeps going instead of crackling.
- Frames go to WII-UU on their own thread: a busy WII-UU no longer slows the game down.
- The log (logs/n64.log) says how fast the game runs every 10 s, and has the core's messages.

## 1.9.78 (2026-10-12)
- Choccy Milk on its own: `choccymilk` (or `java -jar ChoccyMilk.jar`) lists the games in WII-UU's ROM
  folders and plays them in its own window, without WII-UU. It shares WII-UU's settings, saves,
  cores and Java. Keyboard, mouse and controllers; F11 for full screen; `choccymilk GAME` plays a file.
- WII-UU's engine is a library now (engine/, build/wiiuu-engine.jar), which WII-UU and Choccy Milk
  both use: settings, consoles and games, controllers, cores, Choccy Milk and the game screen.
- Choccy Milk: E / R on the keyboard are ZL / ZR.

## 1.9.77 (2026-10-12)
- GamePad screen with Choccy Milk: the phones get the game's own picture instead of a screen capture.
  The exact picture (sharp pixels, the game's shape), up to 60 frames a second, less delay, less
  work for the computer, and no Screen Recording permission needed on a Mac. Settings:
  stream.directFps (60), stream.directQuality (85), stream.maxWidth (854).

## 1.9.76 (2026-10-12)
- Choccy Milk plays N64 (Mupen64Plus-Next, software renderer). It crashed at once before: the core
  logs without checking for a log interface, which Choccy Milk didn't give it (it gives log, perf and
  rumble interfaces now). Cores that run games on their own stacks (libco) no longer die at random
  with a StackOverflowError either.
- Whatever a core prints goes to its log instead of into the picture.
- On an Apple Silicon Mac where WII-UU runs through Rosetta (an Intel Java), Choccy Milk still runs
  natively: an ARM Java and ARM cores of its own (~/.wiiuu/choccy/cores/arm64). Much faster.

## 1.9.75 (2026-10-12)
- Building from source (install.sh in a git clone) no longer leaves out Choccy Milk when the default
  JDK is older than 22 ("This copy of WII-UU was built without Choccy Milk"): build.sh uses a newer
  JDK on the computer (Homebrew's, say), or else takes Choccy Milk from the release zip in docs/.

## 1.9.74 (2026-10-12)
- Choccy Milk needs neither RetroArch nor a Java of yours: when there's no Java 22+, the first game
  downloads one for it (Eclipse Temurin 25, about 50 MB, into ~/.wiiuu/choccy/jre) and then starts by
  itself; without RetroArch, cores download into ~/.wiiuu/choccy/cores.

## 1.9.73 (2026-10-12)
- Mac installer: Homebrew runs as ARM on Apple Silicon even from a terminal in Intel (Rosetta) mode,
  which it refused before ("Cannot install under Rosetta 2"), and an outdated Java gets upgraded.
- Choccy Milk finds Java in Homebrew's Cellar too, and only uses a Java built for the same processor
  as WII-UU's (an ARM core can't load into an Intel Java).

## 1.9.72 (2026-10-12)
- Choccy Milk is a switch of its own now: switched on, it plays every console it has cores for, not
  only in RetroArch mode (on a Mac, N64 went to mupen64plus instead). Left alone it follows RetroArch
  mode as before.
- Choccy Milk finds Homebrew's Java on a Mac (`brew install openjdk`; the installer offers it), and
  when it's on but there's no Java 22+, WII-UU says so instead of quietly using another emulator.

## 1.9.71 (2026-10-12)
- **Choccy Milk**: WII-UU's own player for RetroArch's cores. In RetroArch mode games now play inside
  WII-UU's window instead of in RetroArch: no second window, no fullscreen switching, nothing to
  freeze or lose focus. The phones' buttons and sticks go straight to the game; HOME saves and goes
  back to the menu. It uses RetroArch's cores (the Snap's too) and BIOS files and keeps its own saves.
  Cores that need OpenGL still play in RetroArch, by themselves. Choccy Milk needs Java 22 or newer
  beside WII-UU's (`sudo apt install openjdk-25-jre`); *Settings > Games > Play with Choccy Milk*
  turns it off.

## 1.9.70 (2026-10-11)
- Two switches for finding out why RetroArch doesn't show a game: `retroarch.fullscreen=false` starts
  it without `-f`, `retroarch.appendConfig=false` without WII-UU's settings for it.

## 1.9.69 (2026-10-11)
- RetroArch as a Snap (/snap/bin/retroarch) is understood now: WII-UU uses the Snap's own cores and
  settings (~/snap/retroarch/common/.config/retroarch) and puts the settings it gives RetroArch where
  the Snap can read them (~/snap/retroarch/common/wiiuu). Leftovers from earlier versions in the
  Snap's settings are undone too.
- RetroArch's full screen is a borderless window for games WII-UU starts, instead of switching the
  screen mode, which left the picture frozen (black, a notification stuck) on some X11 desktops.

## 1.9.68 (2026-10-11)
- Back to how games started in 1.9.65 (no window activation, no extra step before an N64 retry).
- RetroArch no longer keeps settings WII-UU gives it for one game: it used to save them into its own
  config when the game ended (WII-UU's N64 renderer options, the RetroAchievements sign-in), so they
  applied to every game afterwards. WII-UU now tells RetroArch not to save on exit for games it
  starts, and undoes what earlier versions left in RetroArch's config (without changing the file).

## 1.9.67 (2026-10-11)
- Games in RetroArch no longer freeze right at the start (a black or dark screen with a notification
  that stays): 1.9.66 activated the emulator's window from outside, which upset RetroArch on some
  desktops. That's off again (`launch.focusEmulator=true` turns it on for those who need it).

## 1.9.66 (2026-10-11)
- Buttons from the phone reach the game again when WII-UU types them as keys: on Linux (X11, with
  xdotool) WII-UU now brings the emulator's window to the front itself once it opens, instead of
  hoping the window manager does. That mattered most when WII-UU restarted an N64 game by itself
  (after switching to the software renderer or the interpreter): the new RetroArch window could
  open without getting the keyboard.

## 1.9.65 (2026-10-11)
- N64 in RetroArch mode: when the N64 core's recompiler crashes ("Init new dynarec", error 139: some
  ARM computers, like a Raspberry Pi 5), WII-UU switches to the core's interpreter (slower, but it
  works everywhere) and starts the game again. *Settings > Games > N64 processor* picks Automatic,
  Recompiler or Interpreter yourself.

## 1.9.64 (2026-10-11)
- N64 games in RetroArch mode no longer just crash with error 139 ("[GLX] Failed to create new
  context") on computers whose graphics driver can't give the N64 core the OpenGL it wants: WII-UU
  notices, switches N64 to the software renderer (Angrylion: no OpenGL needed, slower) and starts the
  game again. *Settings > Games > N64 renderer* picks Automatic, OpenGL or Software yourself.
  RetroArch's own settings aren't changed.

## 1.9.63 (2026-10-11)
- Sign in on your phone: *Enter on your phone* on the RetroAchievements (and ScreenScraper) account
  page shows the fields on every connected phone, to type with its keyboard instead of the TV's.
  WII-UU checks the sign-in and tells you on the phone and the TV whether it worked. Phones only see
  this while the TV asks, and never secrets that are already set.

## 1.9.62 (2026-10-11)
- RetroAchievements: enter your user name and Web API key under *Settings > Games > RetroAchievements
  account* and every game tile shows your progress (a trophy and "12/40", gold at 100%). Games are
  recognized by their ROM hash, like RetroAchievements does, or by title. After playing, WII-UU tells
  you what you unlocked. With your password too, RetroArch mode signs RetroArch in so achievements
  unlock while you play (with an optional hardcore mode).

## 1.9.61 (2026-10-08)
- A boss fight in Settings > Developer: you, a little GamePad, against WII-UU, which has a gun.
  Dodge its shots (five hearts, a tiny hitbox) and shoot back with A / Space. Three phases: a
  pistol ("Pew pew."), two pistols ("Twice the fun."), and A BIGGER GUN ("BRRRRRRT."). With its own
  driving music, angry eyebrows, and opinions ("Skill issue."). Esc or − quits; WII-UU is a good
  sport about it afterwards. Mostly.

## 1.9.60 (2026-10-08)
- WII-UU keeps you company outside the setup guide too. In the menu's bottom-left corner it walks
  in, says hello by the time of day, watches the selection with its googly eyes, now and then says
  something about the console, game or dock button you rest on ("No N64 games yet. Copy some into
  roms/n64 and press -."), reacts to the GamePad code ("Scan me! Well, the code.") and the power
  menu ("Noooo, stay a little!"), welcomes you back after a game, and has something to say when
  you click it. In Settings it stands under the categories with a line for each ("Careful in here.
  This is where the serious stuff lives.") and reacts to switches ("Ouch." when the music goes off).
  Only the setup guide gives it a voice. *Settings → Look & sound → WII-UU helper* turns it off.

## 1.9.59 (2026-10-08)
- The music-making idle activity now really has Super Mario Bros. in it: the lead of WII-UU's
  Future House track plays the opening of the overworld theme as a square wave, and the piano roll
  shows its notes. (This replaces 1.9.58's folder for your own MIDI file.)

## 1.9.58 (2026-10-08)
- Your own tune for the music-making idle activity: put a MIDI file into `~/.wiiuu/studio/` and
  WII-UU plays its melody as the lead of its Future House track (the highest of the file's busier
  tracks, fitted to 128 BPM), shows it in the piano roll, and drags in a file with its name.
  Without one it plays its own tune. Settings > Developer shows where the folder is.

## 1.9.57 (2026-10-08)
- WII-UU's Future House banger can be heard now: the menu music pauses for the music-making idle
  activity, and you hear the track come together part by part as it appears on screen (kick,
  clap, hats, sub bass, saw chords, vocal chops), stop for the piano roll, come back with the
  "Mario" lead, build up with a snare roll and riser, and drop. Then the door bangs, sirens, the
  KA-CHUNK of the stamp and one lonely note. All synthesized by WII-UU; the "Mario" lead is an
  original tune, not Nintendo's. The menu music comes back when the scene ends or you take over,
  and with menu music off the scene stays silent.

## 1.9.56 (2026-10-08)
- A hidden Developer tab in Settings: press *System → Check for updates* 7 times in a row ("You're
  3 steps away from being a developer."). It starts any idle activity right away (Tetris, Pong, the
  ROM website, amazin.shop, decorating the menu, fan mail, fanfic.com, the Future House banger),
  or all of them shuffled. *Hide the Developer tab* puts it away again.

## 1.9.55 (2026-10-08)
- A new idle activity: WII-UU makes music. In "FL Stoodio" (made up) it builds a Future House
  track bar by bar (kick, clap, hats, sub bass, saw lead, vocal chops, sidechain on everything),
  head-bangs along with its headphones on, and then has an idea: the Super Mario Bros. theme, but
  Future House. Build-up, DROP!!, export, upload... "Copyright claim. A team is on its way to
  you." Red and blue lights, BANG BANG, and the COPYRIGHT S.W.A.T. team bursts in. "It's a REMIX!
  Fair use!" A giant stamp says TAKEDOWN (KA-CHUNK!), and they leave with its MIDI keyboard. "New
  track. 100% original." One note. "Masterpiece." All drawn and silent: no melody is played.

## 1.9.54 (2026-10-08)
- WII-UU helps you through the setup guide: its googly-eyed card stands in the corner, watches what
  you pick, and talks you through every step out loud, with a speech bubble that types along. It
  reacts to your choices ("Ooh. Mysterious." for dark mode, "Ouch." when the music goes off),
  says hi to your phone when it connects and giggles when you try your controller. It only talks
  in the guide; the music ducks under it. *Settings → System → WII-UU talks in the guide* turns
  the voice off.
- A new idle activity, after bedtime: at 2:47 AM WII-UU sneaks onto its computer to read
  fanfic.com, which SlowNet Broadband (made up) has blocked. "Reason: reasons." Then "still
  reasons", then in secret mode "we can see you in there". A VPN to Antarctica (1 penguin online)
  gets it to chapter 47 of "The GamePad and Me", until SlowNet blocks it again ("Since when do you
  live in Antarctica?"). When the hallway light comes on, the screen goes off and WII-UU is very
  much asleep. Zzz. All drawn: nothing is visited.

## 1.9.53 (2026-10-08)
- A new idle activity: WII-UU reads its fan mail. Letters drop through the door, and it reads them
  one by one in its armchair: Timmy (9) thinks it's the best console ever ("Aww."), Mia drew it
  ("I look amazing. Framing this one."), someone asks whether it can run Crysis ("No. Next.", into
  the bin). The last one is made of cut-out magazine letters. WII-UU reads it in silence, stares,
  sweats a little: "Oh, that's not a fan letter, that's a death threat. Oh, welp. Another one to
  add to my collection." Then it files it in its overflowing THREATS (2) drawer. "Anyway! Great fan
  mail today."

## 1.9.52 (2026-10-08)
- Covers are found online: games without a cover get one from the libretro thumbnails collection
  (or from ScreenScraper, if you add a ScreenScraper account under *Settings → Games*). WII-UU looks
  after every scan; *Settings → Games → Find covers online* and `wiiuu --scrape` do it on demand.
  Covers you have are never replaced, and *Find covers by itself* turns the automatic search off.
- A new idle activity: WII-UU sits down at its computer to decorate the menu. It searches the web
  for box art ("Nope, that's fan art."), prints the pictures, sorts the pages alphabetically
  ("Obviously.") and pins them one by one onto a WII-UU menu on the wall. The pictures are your
  games' real covers, including any it just found.

## 1.9.51 (2026-10-08)
- Another idle sketch: WII-UU goes online shopping on amazin.shop (made up, and only drawn: nothing
  is visited or bought). It picks the sponsored GOLD HDMI cable ($899.99, "1,000,000x better
  picture"), gets talked into RGB lights (+500 FPS), is not jealous of "A REAL Wii U GamePad",
  stutters on the 1-Click button until it has 47 cables ($42,317.53), gets declined ("Card holder is
  a video game console"), tries 100 arcade tokens, sends the owner its wish list, and gets a free
  sample delivered: 1 cm of golden HDMI cable. "Best. Purchase. Ever."

## 1.9.50 (2026-10-08)
- A new idle sketch, between Tetris and Pong: WII-UU goes looking for free games on
  free-roms-totally-legit.biz (made up, and only drawn: nothing is visited or downloaded). It clicks
  the big fake DOWNLOAD buttons, closes pop-ups, downloads `Super_Mario_64_FULL_GAME_100%_REAL.zip.exe`
  at 3 KB/s and opens it: the screen glitches, pop-ups multiply and a VIRUS.EXE bug eats the page,
  until WII-UU flies in with a fly swatter and splats it. The GamePad comments all the way ("Wait,
  why does it end in .exe?", "CTRL+ALT+DELETE!", "That never happened.").
- The idle activities come in a shuffled order, never the same one twice in a row.

## 1.9.49 (2026-10-08)
- WII-UU comes with a reaction video to try: *Minecraft Door* is in the Reactions channel right
  away, with WII-UU's six reactions ("alright, minecraft content!" ... "bruh"). Your own packs sit
  next to it; `reactions.examples=false` hides it.
- Reactions wait for the video to really start before the first one shows (some videos, like AV1
  ones, take mpv a moment to open).

## 1.9.48 (2026-10-08)
- Reaction mode: **WII-UU-Reactions.jar**, a new editor (in the zip and on the website). Drag
  videos in, play them with sound, and type on a timeline what WII-UU says when, with a mood and a
  length; drag reactions around, use quick reactions, and see the caption and the GamePad's bubble
  in the preview. It exports a .zip pack with the videos, captions (.vtt) and thumbnails, or sends
  it straight to WII-UU.
- Packs in `~/.wiiuu/reactions` are the new **Reactions** channel on the home screen. Their videos
  play full screen with WII-UU's reactions as captions, while the GamePad shows the WII-UU logo
  saying each one, in sync with the video. Tap the phone to pause.

## 1.9.47 (2026-10-08)
- WII-UU is a sore loser: when it's losing badly at its idle games it looks around on the GamePad
  ("Nobody's looking, right?"), leaves the phone, and turns up on the TV with googly eyes to cheat.
  In Pong it scrubs its score off the scoreboard and writes 9999999 ("WII-UU WINS (LEGIT)"); in
  Tetris it pulls blocks off its pile, flings them away and fixes its score. Then it goes back:
  "What? I didn't do anything."
- While it's away the phone shows **Catch it cheating!**: catch it in the act and it's BUSTED (on
  the TV and the phone), everything is put back, the computer gets a penalty point, and WII-UU
  sulks back to the GamePad. Catching it doesn't stop it playing.

## 1.9.46 (2026-10-08)
- When nobody uses it for 3 minutes, WII-UU plays by itself on the TV: Tetris (good, but not
  perfect, and more careless as it speeds up) and Pong against the computer, taking turns. The
  GamePad shows the WII-UU logo commenting on its own game in a speech bubble ("Damn!", "TETRIS!!",
  "I lost to a computer. Wait, I AM a computer."), hopping when it's happy and slumping when it
  isn't. Any button or a tap on the phone takes over ("Oh, you're back! I was totally winning.").
  *Settings > Look & sound > Plays by itself when idle* sets the wait or turns it off.

## 1.9.45 (2026-10-08)
- On Linux, WII-UU now draws with the graphics chip (OpenGL) instead of the processor when there is
  a driver for one, as on a Raspberry Pi: much less work for the processor on big TVs. Without a
  graphics chip driver it keeps drawing as before (OpenGL done in software would be slower).
  *Settings > System > Draw with the graphics chip* switches it on or off for good
  (`ui.opengl`), in case a driver draws something wrong.

## 1.9.44 (2026-10-08)
- The GamePad (phone) says **WII-UU is not running** when WII-UU closes, and why: closed, restarting,
  updating, or the computer going to the desktop or shutting down. If WII-UU disappears without a
  word (a crash, the power going off), the phone notices within a few seconds. It connects again
  by itself, and says so, when WII-UU is back.

## 1.9.43 (2026-10-08)
- New Settings, drawn on the TV like the rest of the menu instead of in a window of the computer's:
  categories on the left (Look & sound, Games, GamePad & players, OpenBased, System), and every
  setting on the right. They work with the phone, controllers, the keyboard and the mouse, scroll
  smoothly (also with the mouse wheel), and every change applies and is saved at once.
- Text is typed on an on-screen keyboard steered with the GamePad (or a real keyboard, with
  Ctrl+V to paste); folders and emulator programs are picked in a built-in file browser.
- Each console has its own page (shown or hidden, command, emulator program, games folder), each
  player a page of keyboard keys (A, then press the key, or ◀ ▶ through them), and What's new and
  updates are part of Settings too.
- Choosing a theme or a music track in Settings applies it right away.

## 1.9.42 (2026-10-07)
- Themes, with their own language: small `.wtheme` text files that recolour the whole menu, with
  variables (`let`), colour functions (`mix`, `lighten`, `alpha`, `spin`, `gradient` …), console
  tile colours (one by one, or all at once from their own colours), fonts, and parts for light and
  dark mode. Pick one in Settings > General > Theme; *Make your own…* opens your themes folder with
  a theme to start from and the full reference. WII-UU redraws as soon as you save a theme, and
  says exactly where a mistake is (with "did you mean …?").
- Six themes come with WII-UU: Sunset, Midnight Arcade, Game Boy, Famicom, Ocean and Paper.
- `wiiuu --theme-check FILE` shows a theme's colours (as swatches in the terminal) or its mistake;
  `wiiuu --theme-reference` prints everything the language knows.

## 1.9.41 (2026-10-07)
- The setup guide's controller step is now a live controller test: a GamePad on screen lights up
  every button, shoulder, trigger and d-pad direction you press, its sticks lean the way you push
  them, and it says which controller or phone it came from. + (Start) goes on.
- Changing the look in the setup guide wipes the new theme in, in a circle growing from your choice.
- The first-boot intro has a new cut, a counter racing up to how many consoles WII-UU knows, and
  says how many games you have ("YOUR 37 GAMES").
- A secret: press ↑ ↑ ↓ ↓ ← → ← → B A in the menu.
- Controllers' top and left buttons count as X and Y (as on the GamePad).

## 1.9.40 (2026-10-04)
- The first-boot intro runs smoothly on a Raspberry Pi, also on a 4K TV: it took up to half a
  second per frame (2-4 frames per second). It is now drawn at 960 pixels wide or less and
  enlarged, and goes down to 640 if the computer still can't keep up.
- `wiiuu --fps` says which screen each line is about (start-up, intro, setup guide, menu), and
  at what size the intro is drawn.

## 1.9.39 (2026-10-04)
- `wiiuu --setup` starts WII-UU with the setup guide, after the first-boot intro, without
  having to go through Settings. Add `--no-intro` to go straight to the guide.
- After an update, the What's new notes wait until the setup guide is closed instead of covering it.

## 1.9.38 (2026-10-04)
- `wiiuu --fps` (or `wiiuu -Dwiiuu.fps=true`) prints the menu's frame rate and paint time every
  two seconds, to help track down stutter. Before, the `-D` setting was ignored when given
  after `wiiuu`; WII-UU now takes any `-Dname=value` setting there.

## 1.9.37 (2026-10-04)
- The start-up animation no longer stutters on the first boot (or a restart into the setup guide):
  getting the intro ready while it played was too much for a Raspberry Pi, especially on a 4K TV.
  Its pictures of the menu are now taken at a quarter of the size or less, one at a time with
  pauses, and its beat is made before the animation gets going. The intro looks the same.

## 1.9.36 (2026-10-04)
A first boot to remember, and a smooth setup guide.
- The first start (and Restart into the setup guide) now opens with an eight-second intro on its
  own beat: the logo slams in, then fast cuts through your real menu (the home screen, a console's
  games, the GamePad screen, your games), consoles flashing by in their colours, a tunnel of
  tiles, and the logo again before the setup guide. Any button skips it.
- The setup guide no longer lags: it used to redraw the whole screen, menu included, about 60
  times a second even when nothing moved. Now it only draws while something moves and reuses
  its background, card and QR code, using about 15 times less CPU on a still step.

## 1.9.35 (2026-10-04)
- Settings → General → Restart into the setup guide: WII-UU restarts and starts with the setup
  guide, start-up animation and all, like the very first time. Your settings and games are kept.

## 1.9.34 (2026-10-04)
A setup guide for the first start.
- On its first start WII-UU now welcomes you with a setup guide on the TV: pick light or dark,
  menu music and sounds, connect your phone as GamePad (it shows when the phone is connected),
  see where your games go and turn on RetroArch mode, learn about controllers, done.
- Animated like a console's own setup: the logo drops in, steps slide, switches glide, and the
  last step ends with a tick and confetti.
- Settings → General → Show the setup guide brings it back any time.

## 1.9.33 (2026-10-04)
Controllers in the menu.
- USB and Bluetooth controllers now work in WII-UU's own menu on Linux and Raspberry Pi, not only
  in games: stick or d-pad to move, the bottom button to open, the right one to go back, the
  shoulders and triggers to turn the page, Start for the GamePad info, Select to refresh.
  Controllers plugged in while WII-UU runs work too.
- Nintendo-style controllers: set input.padConfirm=east to open with the right button instead.

## 1.9.32 (2026-10-04)
- N64 (Mupen64Plus): the phone's buttons were mixed up (N64 A on the phone's B, nothing on A).
  WII-UU now gives Mupen64Plus the phone's layout: A and B as on the phone, ZL = Z, L / R (and ZR)
  = L / R, + = Start, the right stick for the C buttons (X = C-up, Y = C-left too) and the left
  stick for the N64 stick, for every phone that's connected. With a real controller plugged in,
  Mupen64Plus sets it up itself as before.

## 1.9.31 (2026-10-04)
N64 games show a picture on the Raspberry Pi.
- Mupen64Plus built by wiiuu-emulators ran N64 games with sound but a black screen on a Raspberry
  Pi: it was built for desktop OpenGL, which the Pi only offers in an old version. On ARM boards it
  is now built for OpenGL ES, like RetroPie does.
- It now also comes with GLideN64, the better video plugin most N64 setups use, and WII-UU starts
  N64 games with it.
- Already built it? Run "wiiuu-emulators --only mupen64plus" once after updating.

## 1.9.30 (2026-10-04)
Phones work as controllers in RetroArch on Linux and Raspberry Pi.
- RetroArch kept saying "Microsoft X-Box 360 pad ... not configured" and ignored the phone: its
  package on Raspberry Pi OS, Debian and Ubuntu has no controller profiles. WII-UU now tells
  RetroArch the layout of the phone's virtual controller itself, and those messages are gone.
- With a real controller plugged in too, RetroArch's own profiles are used as before.

## 1.9.29 (2026-10-04)
- OpenBased: "Use a token instead" now links to OpenBased's new API tokens page and says which
  boxes to tick. The setup help covers OpenBased installed as a Linux service
  (/etc/openbased/application.yml).

## 1.9.28 (2026-10-04)
Sign in to OpenBased instead of pasting a token.
- Press Sign in with OpenBased (on the phone, or in Settings → OpenBased): OpenBased's own sign-in
  page opens, and after you sign in, WII-UU is connected. No token to copy.
- WII-UU then keeps its own access token in your OpenBased account for a year. Signing in again
  replaces it, and Sign out revokes it.
- OpenBased needs to know WII-UU once: WII-UU shows the lines to add to OpenBased's settings.

## 1.9.27 (2026-10-04)
OpenBased: watch your own movies and shows in WII-UU.
- Connect an OpenBased media server (Settings → OpenBased, or on the phone: Library, + OpenBased)
  and its movies and episodes appear as a channel on the home screen, with their posters, and play
  full screen on the TV, in Console Mode too.
- Videos you started come first, and with mpv they continue where you stopped; your progress is
  saved to OpenBased, so continue watching works in your other OpenBased apps.
- The GamePad controls the video: pause, seek, volume, subtitles. HOME closes it.
- Console Mode installs mpv for this.

## 1.9.26 (2026-10-03)
The phone makes the menu music itself.
- On the Mac, the GamePad page now makes WII-UU's menu music itself, with the same synthesizer as
  WII-UU (it sounds exactly the same), and plays the track WII-UU plays, in step with it. Only
  which track plays, where, and how loud travels over the network, so the music can't stutter or
  lag. The Extended Mix carries on from one track to the next on the phone too.
- A track takes a few seconds to make on the phone when it changes; the music fades in once it's
  ready.
- Your own music files, and the menu's sound effects, still come from WII-UU.

## 1.9.25 (2026-10-03)
- On the Mac, the menu music and sound effects now go to the phone straight from WII-UU's own
  mixer instead of being recorded from the speakers, so they arrive clean. The recording of
  other apps and games leaves WII-UU out, so nothing is heard twice.

## 1.9.24 (2026-10-03)
- On the Mac, WII-UU's own menu music now plays on the phone too, not only the sound of other
  apps and games.

## 1.9.23 (2026-10-03)
Sound on the Mac, take three.
- Mac sound is now recorded inside WII-UU itself instead of a separate helper, so it gets the
  same macOS permissions as the picture (and works from WII-UU.app, whose built-in Java can't
  start a second Java).
- ~/.wiiuu/logs/audio.log now notes how loud the recorded sound is every few seconds, to tell
  "macOS gives silence" apart from "macOS gives nothing".

## 1.9.22 (2026-10-03)
More reliable sound on the Mac.
- When macOS is slow to allow sound recording (for example while a permission dialog waits),
  WII-UU keeps waiting instead of giving up after 20 seconds, and the phone says what it's
  waiting for.
- On macOS 14.2 and newer, if Screen Recording doesn't give sound within 5 seconds, WII-UU
  records the system output another way. macOS may then ask you to allow
  "System Audio Recording".
- Each step is written to ~/.wiiuu/logs/audio.log, to find out what's wrong if there's still no
  sound.

## 1.9.21 (2026-10-03)
Sound on the Mac without the Xcode Command Line Tools.
- The phone's sound on a Mac now comes from a small library built into WII-UU (Objective-C,
  for Apple Silicon and Intel), so it no longer has to be compiled on your Mac first, and Apple's
  Command Line Tools updates can't break it any more.
- It still needs the Screen Recording permission. If it gives no sound, WII-UU falls back to the
  old way by itself.

## 1.9.20 (2026-10-02)
The WII-UU Extended Mix, and a music visualizer.
- Settings > General > Menu music > **WII-UU Extended Mix**: every Future and Color House
  remix non-stop at 128 BPM, like a DJ set. Each track gets 8 bars of drums and bass at its start
  and end, and the next one is beat-matched and blended in over them.
- **Music visualizer**: frequency bars move behind the menu while music plays. Press **V** for
  the full-screen visualizer, with a spectrum ring that pulses with the bass, the waveform and
  the name of the track. V, Esc or B goes back.

## 1.9.19 (2026-10-02)
Color House remixes.
- Every tune, WII-UU's own included, now also comes as a **Color House remix** at 126 BPM:
  bubbly, metallic chord plucks tuned to the chords, a vocal-like lead gliding through vowels,
  a talking bass bouncing around the kick, and crisp hats.

## 1.9.18 (2026-10-02)
Future House remixes.
- Every tune, WII-UU's own included, now also comes as a **Future House remix** at 128 BPM:
  a build-up with the filter opening on the chords, vocal chops, a snare roll and a riser, then
  a drop with kick and clap, sub and bouncing bass, a crisp saw lead and sidechain pumping.
- They play at the same volume as the other tracks.

## 1.9.17 (2026-10-02)
More menu music, each tune in two versions.
- New: Für Elise, the Turkish March, Greensleeves and Pachelbel's Canon.
- Every tune now also comes as a **WII-UU remix**: slower, lightly swung, in the menu's own
  sound with vibraphone and electric piano.
- Settings > General > Menu music, or All of them, taking turns.

## 1.9.16 (2026-10-02)
More menu music, and N64 games fill the screen.
- Settings > General > **Menu music**: besides WII-UU's own tune, 8-bit style versions of
  Korobeiniki (the Tetris theme), In the Hall of the Mountain King and Ode to Joy, or all of
  them taking turns.
- **Add your own…** opens a folder for your own WAV or AIFF music.
- Mupen64Plus games fill the screen instead of a small 640x480 picture.

## 1.9.15 (2026-09-30)
The WII-UU logo on Windows.
- The Start menu and Desktop shortcuts, and the taskbar button of WII-UU started from them,
  show WII-UU's logo instead of Java's. If you pinned WII-UU to the taskbar before, pin it again.
- The window's icon comes in every size, so it stays sharp on scaled displays.

## 1.9.14 (2026-09-30)
Release notes, in WII-UU itself.
- After an update WII-UU shows what's new since the version you had.
- Settings (F1) > General > **What's new** lists the changes in every version.
- Before an update installs, you see what it brings.
- `wiiuu --changelog` prints them in the terminal, and the website has a What's new section.

## 1.9.13 (2026-09-30)
Lighter split screens on Windows.
- The phone's touch screen costs far less: the capture helper shrinks the picture to the
  phone's size before handing it over.
- Finding RetroArch's window no longer starts PowerShell about once a second while you play.

## 1.9.12 (2026-09-30)
The phone's touch screen on Windows shows RetroArch's touch screen.
- It showed the bottom of the TV (the taskbar) when RetroArch's window appeared late; it
  now waits for the window.
- Taps land on the right spot, however each monitor is scaled.

## 1.9.11 (2026-09-30)
Smooth TV picture for split DS/3DS screens on Windows.
- RetroArch's window now reaches from the TV down onto the hidden display, so the TV shows
  the top screen directly instead of a copy, at RetroArch's own frame rate.

## 1.9.10 (2026-09-30)
- Split screens on Windows: the top screen is centred and no longer magnified on scaled
  monitors.

## 1.9.9 (2026-09-30)
- Split screens on Windows: the top screen fills the TV at its own shape.

## 1.9.8 (2026-09-30)
- Split screens on Windows: no more gray or black pictures from the virtual display.

## 1.9.7 (2026-09-30)
- Split screens work when the TV and the virtual display use different display scaling.

## 1.9.6 (2026-09-30)
- Windows: finding and moving RetroArch's window works reliably.

## 1.9.5 (2026-09-30)
- Split screens on Windows: correct TV window size, and RetroArch's window is found.

## 1.9.4 (2026-09-30)
- Split-screen diagnostics: every step goes to `logs/split.log`, plus a desktop picture
  (`logs/split.jpg`).

## 1.9.3 (2026-09-30)
- The virtual display also switches on through Windows' newer display settings.

## 1.9.2 (2026-09-30)
- The TV and the phone say why a DS game's screens aren't split.
- Settings > General > Install virtual display (Windows).
- `wiiuu --split-check` shows what WII-UU sees of your displays.

## 1.9.1 (2026-09-30)
- Split DS/3DS screens on Windows, with the free Virtual Display Driver
  (`install.ps1 -VirtualDisplay`).

## 1.9.0 (2026-09-30)
Split DS/3DS screens, like a DS game on a Wii U: the top screen big on the TV, the touch
screen on the phone.
- In RetroArch mode on Linux (X11); Settings > General > Split screens.

## 1.8.4 (2026-09-30)
- Windows with display scaling: the TV stream shows the whole screen, not its top-left
  corner, and taps land where they should.

## 1.8.3 (2026-09-30)
- The phone's second screen works in RetroArch mode (it waited for a melonDS window).

## 1.8.2 (2026-09-29)
- macOS: the helpers build again after Command Line Tools updates.
- Uses much less memory (about 370 MB instead of up to 1 GB).

## 1.8.1 (2026-09-29)
- macOS: the GamePad's buttons keep working after updates (the Accessibility permission
  stays valid).

## 1.8.0 (2026-09-29)
- Buzz! mode: phones become Buzz! buzzers for PS2 Buzz! quiz games.
- 8-player mode: up to 8 phones at once.

## 1.7.0 (2026-09-29)
- PCSX2 and DuckStation get the GamePad's controls for the game, and their settings come back
  unchanged afterwards.

## 1.6.0 (2026-09-29)
- Console Mode: turns a Linux PC or Raspberry Pi into a WII-UU console that boots straight
  into WII-UU, with a Power menu and a Desktop Mode.

## 1.5.0 (2026-09-29)
- RetroArch mode: runs every system that has a RetroArch core in RetroArch, downloading
  missing cores by itself.

## 1.4.0 (2026-09-29)
- Dark mode: Settings > General > Theme (Auto follows the system).

## 1.3.1 (2026-09-29)
- Smooth start-up animation.

## 1.3.0 (2026-09-29)
- Start-up animation with a chime, and background music in the menu.

## 1.2.0 (2026-09-28)
- The PC's sound on the phone: tap Sound.

## 1.1.6 (2026-09-28)
- Lower GamePad screen delay.

## 1.1.5 (2026-09-28)
- macOS: much faster GamePad screen (ScreenCaptureKit).

## 1.1.4 (2026-09-28)
- macOS: faster GamePad screen.

## 1.1.3 (2026-09-28)
- iPhone and Safari: no more blank TV and GamePad pictures.

## 1.1.2 (2026-09-28)
- macOS: no more black GamePad screen; Dolphin's controls work.

## 1.1.1 (2026-09-28)
- macOS: TV mirroring and closing games work; emulators get the right key layouts.

## 1.1.0 (2026-09-28)
- Smooth GamePad screen, real controllers, reliable launching and closing of games, phones
  stay paired, and updates from inside WII-UU.

## 1.0.0 (2026-09-27)
- First release: a Wii U style launcher for emulators, with your phone as the GamePad.
