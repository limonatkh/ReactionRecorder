# Hub ↔ device protocol (version 1, plus version 2 additions at the end)

Read from `SatNet.kt`, `SatHub.kt`, `SatelliteService.kt`. The desktop hub must speak exactly this so the existing Android app connects to it unchanged.

## Transport
- TCP, default port **47600** (`SatNet.PORT`). Each message is one JSON object on one line (UTF-8, `\n`). Field `"t"` is the type.
- Pairing QR (`SatNet.qrPayload`) carries the hub addresses (`host:port`, several IPs), the 4-digit PIN (`[0-9]{4}`, checked by `parseQr`), hub id and hub name. Phones without the app get it from the hub's small web page (`AppShare`).
- `"pong"` uses `sendStamped` (`t2` receive time, `t3` send time, device `elapsedRealtimeNanos`) for clock sync (NTP-style with the hub's `ping` times).

## Control connection (device → hub first)
| dir | t | fields | meaning |
|---|---|---|---|
| dev→hub | `hello` | `pin, id, name, role (mic/both), ver, lid, lleft, own` | join; wrong PIN → `deny {why}` |
| hub→dev | `welcome` | `name, active` | accepted; `active` = running session id or "" |
| hub→dev | `ping` | `id` | clock sync / keepalive |
| dev→hub | `pong` | `id, t2, t3` | stamped answer |
| dev→hub | `lvl` | `l` (0–32767), `rec`, `bat` (%), `free` (MB), `ll` | ~4×/s status |
| dev→hub | `cfgs` | `front, q, portrait, orient, rot, mirror, zoom, exp, torch, gain, aSrc, role, rec` | current settings |
| dev→hub | `caps` | `zmin, zmax, emin, emax, flash` | camera abilities |
| hub→dev | `pv` | `video, audio, level, iv (ms), px` | what preview to send and how often |
| dev→hub | `pvf` | `w, h, snap, j` (base64 JPEG) | preview frame |
| dev→hub | `au` | `d` (base64 PCM) | live audio preview (only when asked) |
| hub→dev | `cfg` | any of `zoom, exp, torch, gain, aSrc (0 natural, 1 surroundings, 2 voice-only), role, q, stab, afx/afy (tap focus 0..1)` | change settings (most only when not recording) |
| hub→dev | `flip` | — | switch front/back camera |
| hub→dev | `start` | `session` | start recording now |
| hub→dev | `stop` | `session` | stop |
| hub→dev | `send` | `session` | upload this session's files |
| dev→hub | `have` | `s` (array) | sessions stored on the device |
| dev→hub | `sent` / `nosession` | `session` | upload finished / not on this device |
| hub→dev | `lic` / `unlic` | `l` | licence grant / revoke; device answers `licok {ll}` / `licerr {why}` |

## Upload connection (separate socket per file)
1. dev→hub `upload {pin, dev, session, name, size}`
2. hub→dev `resume {offset}` (bytes already stored) — or `done` if complete
3. device streams raw bytes from `offset` to the end on the same socket
4. hub→dev `done`

Files per device: `audio.wav`, `video.mp4` (cameras), `meta.json` (`startBoot`, video `first` = first camera frame ns, `flips`, clock info).

## Version 2 additions (app 5.9.0, desktop stage 3)
All optional and backward compatible: an old device ignores unknown `cfg` fields; an old hub ignores the extra `cfgs`/`caps` fields. `hello.ver` = 2.

| dir | t | new fields | meaning |
|---|---|---|---|
| hub→dev | `cfg` | `afLock` (bool) | lock focus where it is now (last tap point, or centre); unlock = continuous AF again. While locked, a tap (`afx/afy`) refocuses and stays locked |
| hub→dev | `cfg` | `focusDist` (float, diopters; 0 = infinity; -1 = auto) | manual focus; ignored if `caps.manualFocus` is false. While manual, taps don't change focus |
| hub→dev | `cfg` | `aeLock`, `awbLock` (bool) | lock exposure / white balance (Camera2 `CONTROL_AE_LOCK`, `CONTROL_AWB_LOCK`). A tap then meters only what isn't locked |
| hub→dev | `cfg` | `awb` = `auto` / `daylight` / `cloudy` / `indoor` / `fluorescent` | white-balance mode |
| hub→dev | `cfg` | `fps` (24 / 30), `lens` (Camera2 id from `caps.lenses`) | not while recording; rebinds the camera. `lens` also sets front/back |
| hub→dev | `cfg` | `restartCam` (true) | rebind the camera; while recording it is logged like a flip in `meta.json` `flips` |
| hub→dev | `cfg` | `name` | rename the device (max 40 chars) |
| dev→hub | `cfgs` | `v:2, name, stab, afLock, aeLock, awbLock, awb, focusDist, fps, lens` | current values |
| dev→hub | `caps` | `v:2, manualFocus, minFocus (diopters), fpsRanges [24,30], awbModes [...], aeLockOk, awbLockOk, lenses [{id, front, focal}], lens` (current id) | abilities of the bound camera (sent after each bind) |
| hub→dev | `cfg` | `screenOff` = `off` / `now` / `10s`, `lockNow` (true), `wakeNow` (true: turn the screen back on for 3 s) | turn the screen off for real (DevicePolicyManager.lockNow, device admin with force-lock only; the phone asks once). `screenOff` applies after recording starts |
| dev→hub | `cfgs` | `screenOff, adminOk` | current screen-off choice; whether the admin permission is granted |
| dev→hub | `lvl` | `temp` (PowerManager thermal status 0–6), `rssi` (Wi-Fi dBm), `camOk` (while recording: a new camera frame arrived in the last 3 s), `scr` (screen on, PowerManager.isInteractive) | for alerts |

Desktop-only (no protocol change): marks ⭐✖ go to `markers.json` in the session (`[{e: hub ns, k: "star"|"oops"}]`, the file the phone editor reads; sessions from before 2026-12-22 had `marks.json` and are converted when sent); "quick check" is a 5 s session with `kind: "check"` and id `c…`.
Not yet: `saver`, `lvl.drops`.

## Version 3 additions (app 5.9.3, desktop stage 5): hand a session to a phone for editing
The laptop hub records the session in exactly the phone's `SessionStore` layout (`session.json`, `pauses.json`, `markers.json`, `<dev>/audio.wav|video.mp4|meta.json`; laptop mics are devices `pc-…` with one sample `[start, 0, 0]`). All times are on the hub clock (`extra.hubClock = "pc"`, `System.nanoTime`), and the phone's edit pipeline only uses times relative to `start` and the samples, so no clock conversion is needed. `hello.ver` = 3.

| dir | t | fields | meaning |
|---|---|---|---|
| hub→dev | `take` | `session, kind, wall, files: [{p, n}]` | offer this session; `p` is `name` or `dev/name`, `n` the size. `session.json` is last |
| dev→hub | `takep` | `session, pct` | receive progress (0–99) |
| dev→hub | `took` | `session, ok, why` | finished (ok) or failed (why); pressing send again resumes |

Fetch connection (separate socket per file, mirror of upload):
1. dev→hub `fetch {pin, dev, session, path, offset}` (`offset` = bytes already in `path.part`)
2. hub→dev one JSON line `file {size}` (or `nofile`), then raw bytes from `offset` to the end; the device closes when it has them all.
The hub only serves files it listed in the last `take` for that session. The phone writes into its own `SessionStore.dir(session)` and renames `.part` files when complete; `session.json` arrives last, so the session shows in "My projects" only when complete.

Laptop mic timing: Windows delivers audio late, so `meta.json` times come from the earliest arrival per 5 s (`clockV: 2`), and after the phone files arrive `SoundAlign` compares the mic with a phone that heard the same sound and shifts `t0/t1` (`audio.fix = {ms, r, ref}`; `ref` empty = no clear shared sound, last measured value used). Phones are checked against each other the same way (reference = lowest network delay): a clear difference of 12 ms or more moves the whole device through `devices[].nudge`; the result is in `sync.json`. All of this waits until every phone's files have arrived.
`devices[].useA = false` (muted in the control room): the phone editor never mixes that audio; it only uses it to detect who speaks when the person has no other mic.
