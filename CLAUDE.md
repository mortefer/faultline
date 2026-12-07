# Faultline: VAG diagnostics over WiFi (VNCI 6154A)

Repo: `faultline` (owner's personal repo).

An Android app that connects to a **VNCI 6154A** diagnostic interface over its WiFi hotspot
and, for the first version:

1. Lists the control modules in the car
2. Reads each module's identification (part number, software/hardware version, system name, serial)
3. Reads fault codes (DTCs)
4. Clears fault codes

The VNCI's protocol was worked out by capturing ODIS-E on a Windows laptop (Phases 0 and 1,
done 2026-11-30). **[docs/FINDINGS.md](docs/FINDINGS.md) holds every confirmed fact with its
evidence. Read it before any protocol work.**

The project will be **open source**.

### Two folders

| Folder | What | In git? |
|---|---|---|
| `~/Personal/Audi/faultline` (this one) | Code repo: this file, `docs/` (FINDINGS, PROTOCOL), `tools/` (Python dev tools), Kotlin project | yes (owner's personal repo) |
| `~/Personal/Audi/vnci-android` | **Private research archive**: `captures/` (pcaps, TLS key logs, ODIS/PDU API logs, timelines; contain the VIN and VNCI serial), Windows capture scripts `tools/*.ps1`, capture guides `docs/*.md` | **never** |

Capture paths in FINDINGS.md (`captures\...`) are relative to the archive. Files generated from
captures (timelines, `messages.jsonl`) are written **into the archive**, next to their capture.
Anything copied into this repo from captures (e.g. replay fixtures) must have the VIN and the
VNCI serial replaced with placeholders first.

## Current status (2026-12-02) and next steps

- **App on the Passat and a 2019 Skoda Rapid (2026-12-02 afternoon, FINDINGS 17.4, 18):** Passat module list and
  fault scan work (25 modules, 04/37/62/72 fail fast, no stall); its TP2.0 modules need KWP `1A 9B/91/86` for
  identification (not done). Rapid: UDS gateway refuses `22 2A 2A`, no list; modules from `3E 00` only (778 unknown);
  faults read. **The app loses its sockets ~5 s after going to the background** (Google search button) and never
  reconnects. **Written 2026-12-02 (owner approved; built, lint clean, not yet installed or tried at a car):**
  foreground service while connected + automatic reconnect + "Reconnect" button (FINDINGS 18); KWP `1A 9B/91/86`
  identification when a TP2.0 module refuses `22` (FINDINGS 17.4). Owner: the Rapid's module list is fine as is
  (UDS responders only). To check at a car: open the search button mid-scan and come back; "Read identification"
  on the Passat.
- **Second car, 2012 VW Passat B7 (PQ46), 2026-12-02 (FINDINGS 17):** the app failed (no UDS gateway at 0x710).
  ODIS captures (`captures\02_passat_b7`, project VW46X) show a **TP2.0 gateway at 0x1F** with the list `22 04 A1`
  (address, TP2.0 destination, installed/fault flags). **Owner decision: modules come only from the gateway**, no
  per-car lists. Written (not yet tried at a car): `core/ModuleList.kt` (UDS gateway, else TP2.0 gateway; functional
  `3E 00` over every 11-bit response ID; transport per address: UDS responder in the lookup → gateway's TP2.0
  destination → lookup TP2.0), `AddressBook.VW` (one VW-wide lookup, MLB + Passat entries with evidence), CLI
  `modules` and the app's `listModules`/`readVin` use it. **Next at the Passat:** `$B modules`, then `$B dtc --tp20 0x1F`
  and `$B dtc --module 0x714`; then the app. New on this car: TP2.0 channels to 04/37/62/72, which ODIS never opened
  (watch for a stall like FINDINGS 13). At the A6: `modules` again (wide functional table now) and whether its UDS
  gateway answers `22 04 A1`.
- **Done:** protocol fully worked out (PROTOCOL.md); `:core` + `:cli` talk to the real VNCI without ODIS
  (Milestones 2 and 3.1–3.3 passed at the car: ident, faults, gateway module list, TP2.0); `clear` written
  (3.4) but **not yet tested at the car**; Android `:app` runs on the owner's Pixel with **demo data**.
- **Pending car session** (engine **off**, ignition on, ODIS closed, Mac on the VNCI WiFi; from this folder,
  `B=cli/build/install/faultline/bin/faultline`):
  1. `$B dtc --address 5F`, `$B clear --address 5F`, `$B dtc --address 5F`. **Owner chose 5F as the clear test**
     ("those errors are clearable"). Expect `00 06 13` (status 09, failing now) may return, `00 1A 0B` (08) should stay cleared.
  2. `$B ident --tp20 0x31`: is address 05 (Kessy) on TP2.0 0x31? Address 04 is still unknown.
  Record results in FINDINGS (new section) and update the status here.
- **Real VNCI in the app (written 2026-12-01, not yet tried at the car):** `data/VciVehicleRepository.kt`
  (same steps as the CLI `modules`/`ident`/`dtc`/`clear`; one operation at a time; clear re-checks ignition and
  battery on the VNCI right before sending, once), `data/VciWifi.kt` (uses the VNCI network if the phone is already
  on it, else `WifiNetworkSpecifier` with the password; SSID `VAS6154` = any VNCI by prefix; sockets bound to that
  network), `data/AppSettings.kt` (SSID/password/demo in private SharedPreferences, plain text). Demo is now **off by
  default**; Settings switch works while disconnected. Status (battery/ignition) polled every 5 s. Per-module read
  errors shown in the list and detail instead of crashing. Multicast discovery not used (fixed IP in hotspot mode).
  TLS accepts any cert and logs if it differs from the known one. First car test: watch the Log screen.
- **Fault codes display (2026-12-01, corrected same day, FINDINGS 16):** KWP as 5-digit decimal (`08 2F` → 02095); UDS
  as **VAG's number = all three bytes as one decimal**, 6 digits (`00 06 13` → 001555 = "Check Software Version
  Management", VCDS "1555 … B201A 00"). The SAE letter code is not derivable from the bytes; shown only for engine 01
  and gearbox 02 (lower two bytes, `00 06 01` → P0601, matches the owner's table `P0011 | 000017`). Top byte ≠ 00 →
  treated as SAE format (code + failure type). Pending car check: `19 01 FF` on 5F and 01 (DTC format identifier).
  Descriptions/causes/solutions looked up by these keys. Of the A6's faults only 02095 (Component Protection Active)
  is in the table. **Owner decision: VAG number → SAE pairs that cannot be derived are added to the local CSV**
  (6-digit number in the row's `decimal_code` and `all_codes`), not to the code: B201A row has 001555 (SVM).
- **Garage (2026-12-01, owner-approved scope):** every scan is saved automatically (after each module read, the end of
  the scan, each clear, and on disconnect) to app-private `files/garage/<VIN>/scans/<yyyyMMdd-HHmmss>.json` with
  `car.json` (VIN, editable name). VIN read with `22 F190` from the gateway (fallback engine). Garage → car → scans →
  read-only review in the normal screens (clear disabled, banner with the clear events). Demo scans go to car key
  `demo`. Code: `data/Garage.kt`, `ui/screens/GarageScreen.kt`, recording in `AppViewModel`. Later: compare scans,
  mileage, export.
- **Traffic logs on the phone:** every VNCI session writes the full log (wire traffic, WiFi steps, failures) to
  `files/logs/<yyyyMMdd-HHmmss>.log` (last 30 kept; `data/SessionLog.kt`); the scan JSON names its log file.
  Pull (debug build): `adb shell run-as com.mortefer.faultline ls files/logs`, then
  `adb exec-out run-as com.mortefer.faultline cat files/logs/<name> > <name>`.
- **Fault display (2026-12-01, owner-approved):** state chip Active / Intermittent / Pending / Stored for UDS and KWP
  (`Dtc.state`, FINDINGS 15) + "Warning lamp"; grey line `<hex> · <VAG decimal> · status XX · type NN`; copy text has
  everything. Modules read without faults are green (`okColors`), with faults red, unread neutral. Google search
  button per fault: "<car name> DTC <code> <description>" (car name from the Garage; none for an unknown car).
- **Second app car test (2026-12-01 13:01) passed** (FINDINGS 14): full fault scan in ~11 s, 62 identification with
  the batched TP2.0 request, 05 = TP2.0 0x31 (J393) confirmed, **clears of 5F and 36 done and verified** (the
  pending CLI car session below is therefore covered; 02095 on 36 returns as expected).
- **First app car test (2026-12-01): module 62 hung the VNCI** (FINDINGS 13). Fixed approach: one channel per module,
  stalled links get no more requests, TP2.0 timeout 10 s, identification during scan optional (default off, "Read
  identification" button on the module list). To verify at the car.
- **UI points answered by the owner (2026-12-03):** the list title keeps "38 modules" (gateway's 37 + amplifier 47);
  battery shows two decimals with a dot whatever the locale, "12.45 V" (`formatVolts()` in `data/VehicleRepository.kt`;
  the VNCI reports mV, values seen so far are multiples of 10 mV); APK size (63 MB debug) is fine.
- **Launcher icon (2026-12-01, owner chose option "2a"):** adaptive vector icon, OBD-II socket outline with a fault
  trace, navy `#1D3550` on pale blue `#D6E0EC`; the foreground doubles as the monochrome (themed) layer.
  `res/drawable/ic_launcher_foreground.xml`, `res/mipmap-anydpi/ic_launcher*.xml`, `res/values/ic_launcher_colors.xml`.
- **Component IDs in fault texts (2026-12-01):** `data/ComponentIds.kt` (VW wiring-diagram letters A–Z, our own
  words); the fault card shows a grey line like "G70 sensor" for IDs in parentheses in the description, **only when the
  text does not already name a kind of part** (owner: "only where usable"; ~20 of the CSV's 1,005 texts, e.g.
  "Mass Air Flow (MAF) (G70)", "Instrument Cluster (J285)"). **Built-in description tables parked (owner: "stick with our CSV for time being"):** evaluated
  OBDex (CC0, generic codes, best texts) and Wal33D/dtc-database (MIT, 528 VW P1xxx titles; skip its Audi rows, they
  are cause lists). SAE meanings are wrong outside engine/gearbox (5F's P0006 is not "Fuel Shutoff Valve"), so any
  such table should apply to 01/02 only. riz4d/OpenVAG has no data (a Ross-Tech scrape, db not published).
- **Uncommitted work:** everything since the owner's first commit. Remind the owner to commit (no git by Claude).

---

## Working rules (owner's preferences, apply to every session)

- **Analyze first.** Propose, then wait for approval before implementing anything.
- **Ask when unsure.** There are no stupid questions. Do not guess at facts about the hardware, the car or the owner's intent.
- **No git.** Do not run git commands of any kind. When something is worth committing, tell the owner and they will do it.
- **No tests in the first implementation.** Tests come later, as a separate step, once the functionality is approved.
- **Lint.** Run the project's linter/formatter (ktlint/detekt for Kotlin, `ruff check` + `ruff format` for Python) and fix what it reports.
- **Follow existing code** as the guide for how things are done here.
- **Safety: what our tools may send to the car.**
  - Allowed: read services (`10` session, `3E`, `22`, `19`, and KWP `18`, `12`, `1A`, `21`), and the DTC clear: UDS `14 FF FF FF`, KWP `14 FF 00`.
  - Never: `2E` (ODIS writes workshop code/date `2E F1 98/F1 99` to every module; filter these out when replaying ODIS sequences), `27`, `28`, `2F`, `31`, `85`, `34`–`37`, `3D`, `11`, or OBD mode `04`, unless the owner explicitly approves a specific case.
  - Clear DTCs only with ignition on and engine off, and never retry a clear automatically.
- **Copyright:** do not copy VW/ODIS fault-text databases, ODX data, ODIS/VW binaries or the Rockway keys into this project.
  **Exception (owner decision 2026-12-01):** the 16 KWP fault-type texts (0–15) in `Dtc.KWP_FAULT_TYPES`, in our own words.
  **Fault descriptions (owner decision 2026-12-01):** the owner's `errors/fault_codes_db.csv` (scraped from the Ross-Tech
  wiki, which is "All rights reserved") is **git-ignored** and only bundled into the owner's local builds
  (`copyFaultDb` task in `app/build.gradle.kts` → `assets/faults/`). Never commit it, never publish an APK built with it;
  without it the app shows codes without texts (`data/FaultDescriptions.kt`).
- **Privacy:** captures stay in the research archive (see "Two folders"); never copy pcaps, key logs, ODIS logs or unredacted VIN/serial into this repo. In docs and code write `<serial>`, `<vnci-mac>`, `<vin>` instead of the real values (they are in the archive). `.gitignore` covers the usual suspects as a safety net.
- **Keep docs/FINDINGS.md current.** Every confirmed protocol fact goes there with the capture file and frame numbers that prove it. That file, not chat history, is the project's memory between sessions.

---

## Environment

| Item | Value |
|---|---|
| Development | **Owner's Mac** (from 2026-11-30). Python 3.13 (Homebrew) in `.venv/` (scapy, pyshark, ruff); tshark 4.6 (Homebrew, CLI only); JDK 17 (Temurin); Gradle (Homebrew); Android SDK command-line tools at `$ANDROID_HOME` (`/opt/homebrew/share/android-commandlinetools`); adb. **No Android Studio: Gradle only.** |
| Windows laptop | ODIS-E 22.00, Wireshark, capture scripts (archive `tools/*.ps1`). Used only when a new ODIS capture is needed (new module type, another car, comparing behaviour). The owner can run a Claude session there; give them a self-contained prompt. |
| Interface | VNCI 6154A (clone of VAS 6154A), serial <serial>, image `34.0r00-16207-3691` |
| Test car | 2015 Audi A6 C7.5, MLB, 37 modules: 27 UDS on CAN + 9 TP2.0/KWP (FINDINGS 8.2) |
| Phone | Google Pixel 10a, Android API 37 (`product:stallion`). **Paired with this Mac for wireless debugging** (2026-12-01). Phone and Mac on the home WiFi `192.168.100.0/24` (phone was `192.168.100.9`, Mac `.11`; DHCP, may change). The connect port changes whenever wireless debugging restarts: find it with `adb mdns services` (`_adb-tls-connect`), then `adb connect <ip:port>`; pairing again is only needed if the phone forgets the Mac (then the owner gives the 6-digit code, the pairing port is in `adb mdns services` as `_adb-tls-pairing`). Another adb device on that network (`192.168.100.128:5555`) is **not ours**: never connect to it. Install: `adb -s <ip:port> install -r app/build/outputs/apk/debug/app-debug.apk`; launch: `adb shell am start -n com.mortefer.faultline/.MainActivity`; screenshot: `adb exec-out screencap -p > file.png`. |
| Target cars | VAG cars from **2012 onwards**. Pre-2012 cars are out of scope. **TP2.0/KWP modules inside supported cars are in scope** (owner decision 2026-11-30; FINDINGS 8.3) |

## What we know (summary; details and evidence in FINDINGS.md)

- **Hotspot:** SSID `VAS6154-<serial>`, WPA2-PSK, default password `12345678`. VNCI at `192.168.61.54/24`, which is also the DHCP and DNS server; **no default gateway is handed out**. Same IP after a power cycle.
- **Discovery:** UDP multicast, PC → `239.255.1.1:6154`, VNCI → `239.255.1.2:6154`; the reply carries the serial, IP, lock status and the owner's IP + session ID (single client).
- **Lock channel:** TCP 6154, clear text, fixed 175-byte messages: LOCK REQUEST → set clock → REQUEST MODULES → LOCK SIGN every 5 s → LOCK RELEASE.
- **Diagnostic channel:** TCP 4500, **TLS 1.3**, no client certificate; the server cert is the public mbedTLS test cert (expires 2029-02-10). Inside: 4-byte length + command byte, mirroring the D-PDU API (IoCtl, create link, SetComParams, StartComPrimitive, results/status events). UDS/KWP bytes are in clear inside.
- **The VNCI handles CAN transport itself** (ISO-TP and VW TP2.0). We send a per-link SetComParams block (CAN IDs, or TP2.0 destination byte) and then plain UDS/KWP requests.
- **Gateway J533** (0x710/0x77A): `22 2A 2A` = module address list, `22 2A 26` = installed bitmask, `22 2A 28` = "has fault" bitmask.
- **Faults:** UDS `19 02 xx` / clear `14 FF FF FF`; KWP `18 02 FF 00` / clear `14 FF 00`.
- **Tools:** `.venv/bin/python tools/decode.py ../vnci-android/captures/<folder> [--all] [--out f] [--jsonl f]` turns a capture into a timeline and/or a full message dump (works on Mac and Windows). The protocol spec is **[docs/PROTOCOL.md](docs/PROTOCOL.md)**. `tools/vnci_probe.py` is the minimal TLS + lock proof of concept.

## Open questions

1. ~~SetComParams block layout~~ **Solved** (FINDINGS 9, PROTOCOL 5.6): ODIS's blocks are templates; patch link handle + CAN IDs (ISO-TP) or destination byte (TP2.0). To confirm on first contact: the VNCI accepts a patched block from our client.
2. **Address → CAN ID / TP2.0 destination mapping for other cars.** The gateway list gives addresses only, and `22 2A 29` (bus segment) does not tell UDS from TP2.0. **Owner decision 2026-11-30 (revised the same day): discover from the car, table only as a helper.**
   1. **UDS modules are discovered:** one functional `3E 00` (ODIS sends it too) → every answering response CAN ID → request ID = response − `0x6A` (all 25 non-OBD modules on the A6; engine/gearbox use the OBD pairs `7E0/7E8`, `7E1/7E9`) → read `F197`/`F1AA`/`F187` for a named module. On the A6, 26 of 27 UDS modules answered (FINDINGS 9.1).
   2. **Gateway list** (`2A2A`/`2A26`/`2A28`) gives addresses, installed and has-fault flags.
   3. **Helper table**, keyed by platform (e.g. `MLB`, `MQB`): CAN ID → address (for "17 Instruments" labels and matching with the gateway list) and TP2.0 destinations (TP2.0 modules don't answer UDS broadcasts). Entries need evidence (capture or a named source); unsourced lists may only supply names. Missing entries: the module is shown by its own name without an address number; a TP2.0 address not in the table is shown as "not supported yet".
   Functional requests go to 0x700 only (FINDINGS 10.1); whether the VNCI accepts a wider ID table is tested with `scan --wide`.
3. Still open: the `02` byte 19 flag; whether the VNCI sends tester present itself (`3E 80` in SetComParams). Answered: start-up IoCtls `83`/`85`/`86` are not needed; the greeting arrives right after the handshake (FINDINGS 10).
4. Recovery when the VNCI stops answering (FINDINGS 8.6: empty message, no status events). Per-request timeout, then recreate the link or reconnect.

---

## Plan

Phases 0 and 1 (capturing ODIS) are **done**. The Python client is **dropped**: the protocol is written once in Kotlin, in a module with no Android dependency, so it can be run and debugged from the Mac against the real VNCI and then reused unchanged by the app.

```
:core  plain Kotlin/JVM, no Android: discovery, lock channel, TLS, framing, links + SetComParams,
       UDS + KWP, gateway list, DTC decoding, transport interface (real + replay)
:cli   command-line tool for the Mac, uses :core, talks to the real VNCI
:app   Android app (Jetpack Compose), uses :core
```

### Milestone 1: full message export and protocol spec. **Done 2026-11-30**
Result: `docs/PROTOCOL.md`, FINDINGS section 9, `decode.py --jsonl`. Steps as planned:
1. Export every decrypted TCP 4500 / 6154 message in full (the timelines truncate long ones) from the archive's `captures/00b_tls` and `captures/01_phase1_all` to `messages.jsonl` in each capture folder (stays in the archive): frame, time, direction, port, hex payload. Reassemble messages split across TLS records. Use tshark + key logs, as decode.py does.
2. Write `docs/PROTOCOL.md`: discovery, lock channel, TLS details, framing, every command used, SetComParams layout (UDS and TP2.0), primitive request/result/status layout, errors and timeouts, gateway list, UDS/KWP fault services. Mark anything inferred as **(verify)**.
3. Improve `tools/decode.py`: TP2.0 destination labels, KWP/OBD service names (it currently flags KWP `18`/`12`/`1A` as "NOT READ-ONLY" and mislabels `82`).

### Milestone 2: `:core` + `:cli`, first contact. **Done 2026-11-30** (car test passed, FINDINGS 10)
- Gradle 9.9.3 wrapper, Kotlin 2.4.21, JVM toolchain 17, ktlint 1.8.0 (`./gradlew build ktlintCheck`; `ktlintFormat` fixes style). Package `com.mortefer.faultline.core` / `.cli`. ComParam templates are resources extracted from the captures (`core/src/main/resources/.../comparams/`). Encoders verified byte-identical to ODIS offline (FINDINGS 9.2).
- Run: `./gradlew :cli:installDist`, then `cli/build/install/faultline/bin/faultline <command>`; commands `find-vci`, `info`, `ident [--module 0x714]`, `scan [--names]`; options `--host`, `--any-cert`, `--odis-startup`, `--log`. Wire logs go to `logs/` (git-ignored).
- Car test plan (owner at the car, ignition on, engine off, ODIS closed, Mac joined to the VNCI hotspot): `info` → `ident` → `scan` → `scan --names` → `find-vci`. If something fails, retry with `--odis-startup`. Record results in FINDINGS.
- ~~Broader functional ID list: deferred~~ **Resolved** (FINDINGS 10.1): a functional request is one CAN frame to 0x700; the ID table only selects which responses to accept. `scan --wide` uses this.
- Every request and response logged in hex.
- `:core` enforces the safety rules itself: an allowlist of services; anything else is refused before it reaches the socket.

### Milestone 3: `:cli` full feature set (owner approves the clear step separately)
Steps 1–3 **done 2026-11-30** (car test passed); step 4 needs the owner's separate OK; then step 5.
1. Read DTCs: `dtc <module> [--details]`. UDS `19 02 04` + `19 02 08` merged, status bits decoded (ISO 14229); KWP `18 02 FF 00`, 2-byte code + 5-digit decimal, KWP status shown raw (not decoded yet).
2. Module list: `modules` = gateway list (`2A2A/26/28/29`) + functional scan + TP2.0 channels, labelled from `AddressBook.MLB` (64 UDS entries from ODIS's log, FINDINGS 10.1; 9 TP2.0 entries confirmed at the car by their own F197/F1AA, plus 05 → TP2.0 0x31 as a guess to test). `scan --wide` accepts every 11-bit response ID (safe: the request is one frame to 0x700).
3. TP2.0: `--tp20 <dest>` or `--address <TP2.0 address>`; link type `0x64`, ODIS's 286-byte template with the destination byte; KWP allowlist in `SafetyPolicy`; session ends with KWP `82` in STOPCOMM. Encoders byte-identical to ODIS (TP2.0 SetComParams, `18 02 FF 00`, STOPCOMM `82`).
4. Clear: `clear <module> [--engine-running-ok]`. **Code done 2026-11-30 (owner approved), car test pending.** Refuses with ignition off, or battery > 13.5 V (engine probably running) unless overridden; shows the faults; the user must type `CLEAR`; sends UDS `14 FF FF FF` / KWP `14 FF 00` once (default session, like ODIS, FINDINGS 12); reads the faults again. **Test on 5F (owner's choice)**; 36 (permanent Component Protection faults that come straight back) is optional.
5. Replay transport that answers from `messages.jsonl`, for working without the car.
- Car test of 1–3 passed 2026-11-30 (FINDINGS 11). Still to try: `ident --tp20 0x31` (Kessy, address 05?); address 04 is listed by the gateway but not yet reached.
- Not supported yet: physical links to 29-bit / extended-addressing modules (not on the A6).

### Milestone 4: `:app` (Android)
**UI on demo data built 2026-12-01 (owner approved); installed and running on the Pixel, no crash; waiting for the owner's layout feedback.** SDK packages installed (owner accepted the licenses): `platforms;android-37.0`, `platforms;android-37.2`, `build-tools;37.0.0`. AGP 9.5.3 (built-in Kotlin; only the Compose compiler plugin), compileSdk 37.2 (Compose BOM 2026.11.01 requires ≥ 37.1), targetSdk 37, minSdk 29, JDK 17. `gradle.properties` sets a 4 GB Gradle heap (dexing the extended icon set OOMs at the default). Build: `./gradlew :app:assembleDebug`; install over wireless debugging: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
- `VehicleRepository` interface; `MockVehicleRepository` answers from `app/src/main/assets/demo/a6_c7.json`, made by `tools/make_demo_fixture.py` from the Phase 1 capture (VIN, serials, FAZIT redacted). Simulated clear: UDS faults with testFailed come back, others go; KWP seat faults always come back. The VNCI-backed repository comes next.
- Screens: Connect, Modules (faults first, part number + SW under each name, copy-all), Module detail (header with part number; Faults tab with status words and clear; Identification tab, every value selectable and copyable, copy-all), Clear dialog (ignition/engine checks, result and what came back), Settings (WiFi fields, not stored yet), Log (share).
- Kotlin, Jetpack Compose, Coroutines; `minSdk` 29, target the latest SDK. App ID / Kotlin package: **`com.mortefer.faultline`** (owner confirmed 2026-11-30). The app ID cannot change after a Play Store release.
- **Joining the hotspot with its password (required):** `WifiNetworkSpecifier` with SSID + `setWpa2Passphrase` (VNCI is WPA2-PSK; default `12345678`). One-tap system approval dialog; the network is app-only. Evaluate `CompanionDeviceManager` to avoid repeated prompts. `WifiNetworkSuggestion` is the less controllable alternative.
  - Settings screen: SSID and password (masked, "show" toggle), pre-filled with the defaults, editable.
  - Store the password encrypted with an Android Keystore key (DataStore + Keystore AES-GCM; `EncryptedSharedPreferences` is deprecated, check current guidance). Never log it or put it in the shareable log.
  - Clear errors: wrong password (`onUnavailable`), VNCI not found, user declined the dialog.
- **Routing (must handle):** the hotspot has no internet, so Android keeps mobile data as the default network and sends unbound sockets there, even to `192.168.61.54`. Use the `Network` from the specifier callback (or `requestNetwork` with `TRANSPORT_WIFI` and `removeCapability(NET_CAPABILITY_INTERNET)`); open all sockets via `network.socketFactory` / `network.bindSocket`, or `bindProcessToNetwork`. Release on disconnect. Fallback help text: turn off mobile data.
- **Finding the VNCI:** the hotspot hands out no default gateway, so use multicast discovery (UDP socket bound to the WiFi network, hold a `WifiManager.MulticastLock`), else `LinkProperties.dhcpServerAddress` (API 30+), else the known IP `192.168.61.54`.
- **TLS:** custom trust manager that checks the server certificate **fingerprint only** (ignore dates, since the cert expires 2029-02-10, and hostname); trust on first use per VNCI serial, warn if it changes. SNI `server`. No accept-everything trust manager (Google Play flags it).
- **Permissions:** `INTERNET`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, `NEARBY_WIFI_DEVICES` if scanning. **Before building, check the current Android docs** for any new local-network-access permission; this area has been changing.
- **Robustness:** keep the lock-channel LOCK SIGN running every 5 s; per-request timeouts; on a stuck VNCI recreate the link or reconnect; screen-off handling (keep screen on while connected, or a foreground service for a long scan). Never retry a clear.
- **Screens:** Connect → module list (gateway list, fault flag per module) → module detail (identification + DTCs) → clear with confirmation (module name, number of codes; read again afterwards and show what returned) → settings → raw log (save/share, password excluded).
- **Identification must be visible and copyable (owner requirement 2026-11-30):**
  - Module list rows show the **part number** (`F187`) and software version (`F189`) under the name.
  - Module detail header shows part number, SW version, HW number/version and component (J number).
  - Identification tab: every DID as label + value in selectable text (`SelectionContainer`); a copy icon per row; **"Copy all"** copies the whole module's identification as plain text (one `label: value` line each, address and name first).
  - Module list: **"Copy all identification"** for every module at once (a text block per module), for pasting into notes, forums or parts searches. Clipboard only, no network.
  - Identification is read once per connection and cached, so copying never waits on the car.
- **DTC display:** UDS 3-byte DTC as hex plus SAE P/C/B/U form and generic description where one exists; KWP 2-byte DTC as hex; status bits as readable flags. Fault codes are copyable too (same "copy" pattern).
- Later (not v1): freeze frames, scan report export, DoIP cars (if the VNCI supports it), VNCI client mode joining the phone's own hotspot (HTTP `/ioctl/...` settings; reading only until the owner approves changing anything).

---

## Deferred work (owner decision 2026-12-02: finish VAG cars first)

### BMW through the VNCI (discussed 2026-12-02, nothing done)
Goal: the same app and VNCI on F/G-series BMWs (roughly 2008+). Owner has a corded OBD-2-to-Ethernet (ENET) cable.
- **Idea:** BMW diagnostic CAN on OBD pins 6/14, 500 kbit/s (to verify). As understood (public knowledge, **verify**):
  tester sends on 0x6F1 with the target module's address as the first data byte; modules answer on 0x600 + address
  with `F1` in that byte = ISO-TP **extended addressing**. ODIS's log shows the VNCI firmware supports 11-bit
  extended addressing (`728.6B`, ID type `<ext>0D`, PROTOCOL 5.6, FINDINGS 9.1/10.1). Inside: UDS, so `:core`'s
  UDS, DTC and SafetyPolicy code carries over.
- **Unknowns:** whether the VNCI accepts different extension bytes for request (module address) and response (`F1`)
  in one entry (A6 example uses the same byte both ways); no capture of the VNCI speaking BMW exists (ODIS is VW only,
  BMW tools do not drive this VNCI), so the ComParams are built from the A6 template and tested read-only. BMW's
  Ethernet protocol (HSFZ) is not standard DoIP, so the VNCI's Ethernet side is probably no use. E-series: other
  protocols, separate question.
- **Plan:** (1) capture BMW's own tool (ISTA / E-Sys) over the ENET cable with Wireshark on the Windows laptop
  (plain TCP, no TLS): connect, module list from the gateway, faults of all modules, identification, no clearing;
  (2) decode, BMW section in FINDINGS (module list request, module addresses, DTC numbering, ident DIDs); (3) CLI:
  one extended-addressing link through the VNCI to one module (e.g. instrument cluster), read identification;
  (4) module list, faults, app.
- **Before starting, ask the owner:** the car (model, year, chassis code e.g. F30/G20), the BMW software on the
  laptop, and whether BMW goes into Faultline or a separate project sharing `:core`. Same copyright rule as ODIS:
  no BMW fault texts or data files.

---

## First thing to do in a new session

1. Read this file ("Current status" first) and `docs/FINDINGS.md` (sections 0a and 9–12 are the newest).
2. Report where the plan stands (which milestone, what's done) and propose the next step. **Do not write code or talk to the VNCI until the owner approves.**

## Code map (for orientation)

- `core/…/core/`: `VciSession` (open: lock + TLS + greeting; `openUdsLink`, `openTp20Link`, `openFunctionalLink`, `openLink(Transport)`; IoCtls), `LockChannel`, `VciTls` (fingerprint trust), `VciConnection` (framing, reader thread, control replies vs per-hCoP queues), `ComLink` (STARTCOMM/SENDRECV/STOPCOMM, 30 s request timeout, skips `7F xx 78`), `Primitive` (02 encoder, 03/04 parsers), `ComParams` (templates in resources: `isotp_header.hex`, `tp20_block.hex`, `functional_entries_mlb_a6.hex`), `SafetyPolicy` (allowlist per `LinkProtocol`), `Diagnostics` (readIdent, readDtcs, readGatewayList, clearPreconditions, clearDtcs), `Dtc`, `AddressBook` (VW-wide address ↔ transport lookup with `Evidence`), `ModuleList` (gateway list + functional scan → modules), `Discovery`, `Uds`.
- `cli/…/cli/Main.kt`: commands `find-vci info ident dtc scan modules clear`.
- `app/…/`: `data/` (`VehicleRepository`, `MockVehicleRepository`, `IdentLabels`), `ui/` (`AppViewModel` with `UiState`/`ClearFlow`, `FaultlineApp` navigation, `CopyText`, `components/`, `screens/`, `theme/`).
- `tools/`: `decode.py` (captures → timeline / `messages.jsonl`), `vnci_probe.py`, `make_demo_fixture.py` (captures → `app/src/main/assets/demo/a6_c7.json`).
- Offline byte checks against ODIS were done with throwaway JShell scripts (not committed): `jshell --class-path core/build/classes/kotlin/main:core/build/resources/main:<kotlin-stdlib jar>`; Kotlin objects are `X.INSTANCE`.
