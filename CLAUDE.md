# ReactionRecorder — notes for Claude

## Who and how
- The owner writes in Palestinian Arabic. **Always reply in Palestinian Arabic**, short and plain, no jargon.
- He often wants an explanation / proposal **before** any change ("ما تعدل، قلي شو منيح"). When he asks for an opinion, answer first and don't edit.
- Be honest about what was tested and what wasn't. He wants everything simulated/tested before delivery when possible.
- Target phone: Samsung Galaxy M13. Laptop: Windows.
- **One Claude Code conversation for the whole project** (decided 2026-11-26, replaces the "two conversations" plan in `docs/HANDOFF.md`): it edits both `ReactionRecorder/` and `desktop/` so cross-app bugs are fixed in one place. A second conversation only for unrelated parallel work, in its own worktree, never on the same files.

- History, decisions and current state from the earlier cloud chat: `docs/HANDOFF.md`.

## Repo layout
- `ReactionRecorder/` — the Android app (Kotlin, views built in code, no XML layouts). Main sources in `ReactionRecorder/app/src/main/java/com/reactionrecorder/`.
- `desktop/` — the Windows control-room app (stages 1–5 built: hub, preview, recording, full camera control, alerts, hand-off to a phone for editing). See `docs/DESKTOP_PLAN.md` and the section below.
- `ux/` — emulator tour (`tour.py`), report checks, browser-join test.
- `.github/workflows/build.yml` — builds the APK and publishes it as a **draft** release (drafts are visible only to the owner).
- `.github/workflows/ux.yml` — full emulator tour (~1.5 h). Results go to a draft release `ux-N` (screenshots, logs, exported videos).
- `secrets.enc` — encrypted bundle with `rr-debug.keystore` (app signing key) and `secret.properties` (owner key data). The workflow decrypts it with the repository secret `RR_KEY`. **Never commit the keystore, `secret.properties`, or the owner code.** Without them a local build still works (debug signing, no owner key), but it won't install as an update over the owner's app.
- The repo is **public**. Anything committed is visible to everyone.

## Build
- CI: `gh workflow run build.yml --ref claude/apk-build`, then download the APK from the newest draft release.
- Local (Windows, Android Studio or `gradlew` inside `ReactionRecorder/`): `gradlew :app:assembleDebug`. To get the real signature locally, decrypt `secrets.enc` into `ReactionRecorder/app/` with the `RR_KEY` password: `openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -in secrets.enc | tar -xf - -C ReactionRecorder/app`.
- Bump `versionCode` / `versionName` in `ReactionRecorder/app/build.gradle.kts` for every delivered build.
- Unit tests: `gradlew :app:testDebugUnitTest` (layout, templates, planner, sync…).

## desktop/ — Windows control room (Kotlin + Compose Desktop)
- The laptop is the hub; it speaks `docs/PROTOCOL.md` v1 unchanged, so the current phone app joins it as-is. All UI text is Arabic (RTL). Code copied from the phone app lives in `desktop/.../Net.kt` (to move to `shared/` later).
- Needs JDK 17 (`JAVA_HOME`). Run: `cd desktop; .\gradlew.bat run`. Tests: `.\gradlew.bat test` (HubTest: real hub + fake device in-process).
- Fake phone (same protocol, sends JPEG snapshots): `.\gradlew.bat fakeDevice --args="127.0.0.1 PIN [count] [--both] [--test] [--badpin] [--secs=N]"`. Use it before testing with a real phone.
- Owner's desktop shortcut: `.\install-local.ps1` builds, copies to `%USERPROFILE%\ReactionRecorderControl` (never under AppData: folders made there from the Claude app are private to it, so the shortcut breaks) and makes the shortcut «غرفة التحكم - ReactionRecorder». Rerun it after every change so the shortcut opens the latest build. Gradle on this laptop needs `-Djava.net.preferIPv4Stack=true` (it's in `gradle.properties`).
- Installer: `.\package.ps1` → `desktop\build\compose\binaries\main\msi\`. It forces an English locale because jpackage/WiX breaks on Arabic Windows (Arabic digits in WiX ids).
- Firewall: inbound TCP 47600–47609 is allowed on Private networks, plus from the laptop hotspot range `192.168.137.0/24` on any profile. Café Wi-Fi is usually "Public", so test over the laptop's Mobile Hotspot.
- Settings (PIN, hub id, preview interval) are stored in `%APPDATA%\ReactionRecorderDesktop\settings.json`, not in the repo.
- Hand-off (stage 5): after all files arrive, "ابعت للجوال للمونتاج" sends the session to a connected phone (app ≥ 5.9.3, protocol v3 `take`/`fetch`); it lands in the phone's "My projects". Session folders already use the phone's layout; times stay on the PC clock (no conversion needed).
- Testing a real phone: laptop Mobile Hotspot + wireless adb (`adb tcpip 5555` once over USB, then `adb connect <phone-ip>:5555`). Drive it with `adb shell input` / `uiautomator dump` (tap by text, not coordinates — the phone may be in landscape).
- Screen: session bar on top, then tabs (devices / people / PC mics / all sessions, `UiPrefs.tab`); each tab gets all the space, because the owner's screen is 1366×768. The QR panel can be hidden. `PeopleTest.wholeScreenOnASmallLaptop` renders it to `build/ui/screen-*.png`: look at it after UI changes.
- Person cards (`People.kt`): who has which camera and mic; written to `extra.people [{n,c,m}]` + `wides`, exactly what the phone editor reads. Unassigned cameras become a person by themselves; a loose mic gets a warning. The rules are pure functions (`plan`, `edited`, `added`) with tests; `PeopleTest` also renders and clicks the cards.
- Phone quirk: when a phone switches mic → camera+mic, it doesn't start its camera for preview by itself; the hub resends `pv` after the `cfgs` role change.

## Laptop editor (stage 1: review, cuts, camera switching, export)
- **The phone's files are the source.** `sharedPhoneFiles` in `desktop/build.gradle.kts` lists the phone files the desktop build compiles as they are (rules, analysis, sync, projects, sound mixer). Edit them only under `ReactionRecorder/`. They may use only what `desktop/src/main/kotlin/android/` shims (Context, SharedPreferences, SystemClock, video duration). Laptop stand-ins for phone-only parts are in `PhoneBits.kt`: no YAMNet, no face detection, Arabic only.
- `studio/Cut.kt` turns `PodStudio.buildJob` into pieces and ffmpeg graphs (framing must match `PodcastRenderer.drawSrc/drawShot` with a still frame); `Exporter.kt` renders pieces and joins them; `Player.kt` is the live preview (sound is the clock); `Editor.kt` = commands + undo on the same `proj/episode.json` as the phone; `EditorUi.kt` = the screen.
- Intel decoding needs `-async_depth 1`: without it every picture comes out 3 frames late (checked by frame hashes on 5 real recordings).
- ffmpeg is not in the repo: `install-local.ps1` copies it next to the app (`RR_FFMPEG` or the Simulation Studio copy). Exports go to `Videos\ReactionRecorder`.
- Not on the laptop yet: names, captions, titles, intro/outro, fades, glow, face following (stage 2), reels (stage 3).
- `StudioTest` builds a two-camera session with ffmpeg (brightness = second, so the test reads the time from the picture) and draws the screen to `build/studio.png`.

## Phone editor
- Quick review (`PodReview.kt` = which moments and what an answer does, pure and tested; `QuickReview.kt` = the sheet): ✖ marks → cut, ⭐ marks → reel, someone talking off-screen or together → who shows, plus long silences and unsure sounds. Answers are saved per project in the session's `review.json`.
- Auto edit (`PodPlan.kt`, pure): one base rule (camera on whoever holds the floor) plus one layer per conversation scenario, listed in the file header and approved by the owner 2026-12-24: thinking guest, short replies, everyone for 3+ at once / group laugh / quick rounds / a talker without a camera, long shared shots broken by solos, rotating listener shots, opening/closing shots. **A hold or effect must never hide someone who took the floor.** One test per scenario in `PodScenarioTest`; add a scenario = add a layer + a test. The laptop editor must reuse this file, not reimplement it.
- Changing the plan rules needs a `PodStudio.PLAN_VER` bump: projects rebuild their automatic shots on next open (manual/locked shots stay).
- Cameras open 1–2 s after a session starts, so the video begins black: `Data.vFirst` cuts it in podcasts and vlogs, and frame grabs skip it (`meta.video.first`).

## Product rules the owner set
- **No floating boxes** (picture-in-picture) in podcast or vlog, in templates or anywhere. Reaction and explainer modes are different and keep theirs.
- Split screen follows the "flip method" (doc: https://claude.ai/artifact/YKLWx9F1ERtNbEvz3Txhrm + `SplitLayout` in `PodLayout.kt`): each person gets the biggest box in the safe range 3:4–4:3 so the crop never ruins them; leftover space is background; side-by-side in landscape becomes stacked in portrait; person 1 is first in reading order (right, top) and positions never change when the speaker changes; optional "main person bigger" (`PodTemplate.multiMain`).
- Podcast templates and vlog templates are separate (`PodTemplate.mode`). Vlog has two built-ins: "بدون مونتاج" and "ثابت — كل الكاميرات", both portrait by default.
- Final stop = hold 1 second. Vlog has pause (paused parts are auto-cut, recoverable in the edit).
- Phones join as **wireless mic** by default; the admin can switch any phone to camera / camera+mic.
- Preview from devices is **not** a live stream: a small snapshot every 2–5 s, so recording quality is never affected.
- No limit on the number of devices or mics.

## Architecture in one paragraph
One device is the **hub** (`SatHub`, TCP port 47600, PIN + QR pairing). Every recording device — including the hub phone itself via 127.0.0.1 — runs `SatelliteService`, records locally at full quality (camera through `Compositor` + `SatVideoRec`, audio through `SatAudioRec` WAV), and uploads files to the hub after stop. The hub keeps a session (`SessionStore`), clocks are aligned (`Finalizer.SatVideoTime`, audio cross-correlation in `PodSync`), then `PodStudio` builds projects (shots, cuts) and `PodcastRenderer` exports with GLES. Messages are JSON lines with a `"t"` type — see `docs/PROTOCOL.md`.
