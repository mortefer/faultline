# FINDINGS

Confirmed facts about the VNCI, its driver stack and the protocol. Each entry
cites its source (capture file + frame numbers, or log file + line).
Capture paths (`captures\...`) are relative to the private research archive
`~/Personal/Audi/vnci-android`, not to this repo.
Items marked **(verify)** are observations not yet confirmed.

---

## 0b. Where to look (2026-12-01)

The live project status and next steps are in **CLAUDE.md "Current status"**. Newest findings here:
section 9 (full message analysis, SetComParams templates, discovery from the car), 9.2 (`:core` encoders =
ODIS bytes), 10 / 10.1 (first contact without ODIS; ODIS's address book, functional requests go to 0x700),
11 (faults, TP2.0 and module list at the car; 5F slow answer), 12 (how ODIS clears one module),
17 (second car, Passat B7 / PQ46: TP2.0 gateway, `22 04 A1` module list with TP2.0 destinations; 17.4 the app
on it), 18 (third car, Skoda Rapid 2019: no gateway list; app loses its sockets in the background).
Sections 0a and 0 below are historical.

## 0a. Status (updated 2026-11-30, after Phase 1 capture `01_phase1_all`; historical)

**Phase 0 and Phase 1 captures are done; the Windows laptop part is finished.** Results: section 8.
Development moves to the owner's Mac (Android SDK installed). Next there:
1. **Decided 2026-11-30: TP2.0 modules are in scope for v1** (section 8.3; CLAUDE.md updated). The client and
   app must handle both link types (UDS `0xa3`, TP2.0 `0x65`) and both fault formats (UDS `19`/`14 FF FF FF`,
   KWP `18 02 FF 00`/`14 FF 00`).
2. `docs/PROTOCOL.md` from sections 6–8; improve `tools/decode.py` (TP2.0 dest labels, KWP/OBD service
   names; it currently flags KWP reads such as `18`/`12`/`1A` as "NOT READ-ONLY" and mislabels `82`).
3. Python client `tools/vnci_client.py` (Mac + VNCI + car, no ODIS needed): ident of 17 first.
4. ~~On the Mac: update CLAUDE.md environment, tshark path in decode.py.~~ Done 2026-11-30: Mac `.venv`
   (Python 3.13), tshark 4.6.10 via Homebrew; decode.py finds tshark on PATH and reproduces the Windows
   `00b_tls/timeline_uds.txt` exactly. **Plan changed (owner approved):** project name **Faultline**; no Python
   client: the protocol goes into a Kotlin `:core` module, tried from the Mac via `:cli`, then reused by `:app`.
   See CLAUDE.md "Plan".
Scratch analysis scripts and their outputs were saved in `captures\01_phase1_all\analysis\`.

## 0. Status and next step (updated 2026-11-30, after `00b_tls`; superseded by 0a)

**Phase 0 is done: the encryption is beaten.** (Section 7.)
- ODIS honours `SSLKEYLOGFILE`; Wireshark decrypts the 4500 channel completely.
- The VNCI needs **no client certificate**. Its server cert is the public **mbedTLS/PolarSSL test
  certificate**. Our own Python probe completed the TLS handshake and received the VNCI's greeting.
  So a phone can talk to the VNCI directly.
- Inside TLS the protocol is a simple length-prefixed binary format that mirrors the D-PDU API
  (ISO 22900-2) calls one-to-one; UDS payloads are in clear inside it (section 7.4).
- **Safety finding (section 7.6):** ODIS-E itself writes `2E F1 98` (workshop code) and `2E F1 99`
  (date) to every module it opens. Raised with the owner; our tools must never do this.

**How to decrypt a capture** (any future capture made with `tools\tls_capture.ps1`-style key logging):
`tshark -r X.pcapng -o tls.keylog_file:all_tls_keys.log --disable-protocol rdpmt -Y "tcp.port==4500 && data"`
(`rdpmt` must be disabled: Wireshark's RDP heuristic otherwise claims the decrypted 4500 data.)
Messages can span TLS records: reassemble per direction and split on the 4-byte length.

**Decoder:** `tools\decode.py <capture folder>` (UDS view) or `--all` (every lock/VCI message),
`--out file`. Uses `all_tls_keys.log` in the folder. Timelines for 00b_tls are saved as
`captures\00b_tls\timeline_uds.txt` and `timeline_all.txt`.

**Owner decisions 2026-11-30:** OK with ODIS writing `2E F1 98/F1 99` during our captures (it is
ODIS's normal behaviour). Approved: decode.py (done), then Phase 1 captures with key logging, then
`docs/PROTOCOL.md` and the Python client (each step proposed first).

**Next (ready, pending car session):** Phase 1 captures with `tools\capture.ps1 -Scenario all`: owner chose
**one continuous capture** (ODIS started once, a `scenario-<name>` marker before each scenario, output
`captures\01_phase1_all\`); single scenarios remain available for redos. Owner guide `docs/PHASE1_CAPTURES.md`.
This is the **last planned session on the Windows laptop** (owner moves development to a Mac with the
Android SDK), so the owner asked for a thorough run. Scenarios, all skippable:
01_connect, 03_ident_01, 04_dtc_read (36, 5F + details of one 5F fault, 62), 05_dtc_clear (module chosen at
the car, YES confirmation), 06_idle, 07_full_scan, 07b_clear_all (ODIS "Erase all DTCs and re-read", YES
confirmation; erases all fault history, resets engine readiness monitors), 07c_ident_all (if ODIS offers it),
08a_not_installed (address 0E), 08b_ignition_off (while connected), 08c_unplug_mid (VNCI unplugged with ODIS
open, then replug/reconnect; replaces 09_reconnect, which is offered if 08c is skipped), 08d_connect_ign_off.
Script logic dry-run tested with stubbed I/O (all paths incl. declined clears).
**When the owner returns:** run `tools\decode.py captures\01_phase1_all`, read `notes.txt` (the owner's answers:
modules with "Event", ODIS error texts, which scenarios ran), and record everything here.

---

## 1. Laptop environment (checked 2026-11-30)

| Tool | Version / location |
|---|---|
| Wireshark / tshark | 4.6.10, `C:\Program Files\Wireshark\tshark.exe` |
| Npcap | installed, service running; `LoopbackSupport=1`, `AdminOnly=0` (captures work without admin) |
| Python | 3.13.17 (user install), project venv `.venv\` with scapy 2.8.0, pyshark 0.6, ruff 0.17.6 |
| Capture interfaces | `tshark -D`: **6 = WiFi**, **8 = NPF_Loopback** (numbers may change; re-check before each capture) |

## 2. Installed diagnostic software

| Component | Location | Version |
|---|---|---|
| ODIS-E (Engineering) | `C:\Program Files\OE` (launcher `OffboardDiagLauncher.exe`), data `C:\ProgramData\OE` | 22.0.0 (`odis.base.engineering_220000.401.1`) |
| ODIS-S (Service), also installed | `C:\Program Files\OS`, data `C:\ProgramData\OS` | 26.0.1 |
| VW D-PDU API (one copy per ODIS) | `C:\Program Files\VW_PDUAPI_OE\PDUAPI_VW.dll`, `C:\Program Files\VW_PDUAPI_OS\PDUAPI_VW.dll` | 34.0.0 |
| D-PDU API root file | `C:\ProgramData\D-PDU API\rdf64.xml` (registry `HKLM\SOFTWARE\D-PDU API\Root File`); lists `VW_D_PDU_API_OE` and `VW_D_PDU_API_OS` | ISO 22900-2 v2.1.1 |
| VAS 6154 Driver Package (official VW) | `C:\Program Files (x86)\Volkswagen\VAS6154 Driver\` | 2.0.13.101 (Build 3865) |
| Windows service | `VAS6154NetUpdSvc` (Auto, running) → `VAS6154NetUpdSvc.exe` | |
| VNCI 6154A Device Manager (Rockway, clone vendor) | `C:\Program Files (x86)\Rockway\VNCI 6154A Device Manager\VCIMngr.exe` | 5.0 |
| Other VCI drivers present (not relevant) | `C:\Program Files (x86)\DiTEST\VAS6356`, `VAS6558` | |

**Architecture finding:** there is no separate VNCI driver. The VNCI pretends to be a
genuine **VAS6154A**, and ODIS talks to it through VW's own D-PDU API DLL
and the official VAS6154 driver package.

## 3. Encryption: the WiFi link is TLS

- The VW D-PDU API talks to the VCI over a **TLS socket**:
  `PDUAPI_VW_#12.log` (OE) line 9978:
  `AModule_CommLib::async_conn<... tls_socket>::asyncReceivePaket(): async_read_until() failed`.
- The Rockway Device Manager **patches the TLS code in the VW DLLs** so they accept the clone:
  `C:\Program Files (x86)\Rockway\VNCI 6154A Device Manager\VCIMngr.log`:
  `Patching TLS in "C:/Program Files/VW_PDUAPI_OE/PDUAPI_VW.dll"... File version 34.0.0.0`
  (same for `VW_PDUAPI_OS`).
- The Rockway folder contains `ca_cert.pem`, `ca_cert_b.pem` (self-signed RSA CA,
  subject `OU=R&D, O=RKW, L=SZ, S=SZ, C=CN`, valid 2022-12-03 to 2122-09-11) and
  `server_key.pem`, `server_key_b.pem` (RSA private keys). What each one is used for
  is **unknown** (verify). Do not copy the keys into this project.
- **Confirmed in capture** (`00_smoke.pcapng` frames 4430 ClientHello, 4437 ServerHello):
  TLS **1.3**, cipher **TLS_AES_256_GCM_SHA384** (0x1302), SNI `server`, TCP port **4500**
  on the VNCI. TLS 1.3 = ephemeral (EC)DHE, so having a server private key does **not**
  allow passive decryption of a capture.
- Whether the VNCI asks for a client certificate cannot be seen (TLS 1.3 encrypts
  CertificateRequest). Still open.
- The TLS library in `PDUAPI_VW.dll` is most likely **mbedTLS**: the error text
  `NET - Reading information from the socket failed` (`PDUAPI_VW_#13.log` line 61765) is
  mbedTLS's `MBEDTLS_ERR_NET_RECV_FAILED` string **(verify)**.
- PDU API log confirms: `connected to 192.168.61.54 port 4500` / `starting TLS session with server`
  (`PDUAPI_VW_#13.log` lines 510–511, 13:56:06.77, same instant as frame 4430's TCP connect).

### 3.1 PKI on the laptop (offline inspection 2026-11-30; public facts only, no keys copied)

- Rockway folder: `ca_cert.pem` and `ca_cert_b.pem` are self-signed RSA-3072 certs
  (`OU=R&D,O=RKW,L=SZ,ST=SZ|GD,C=CN`; valid 2022-12-03..2122-11-09 and 2026-04-11..2126-03-18,
  no BasicConstraints). `server_key.pem` / `server_key_b.pem` are **their** private keys
  (public keys match: SPKI sha256 prefixes `aa9c15aa…` and `d6633b93…`). Guess **(verify)**: the
  VNCI presents one of these self-signed certs as its TLS server cert (the "_b" pair = newer firmware).
- `PDUAPI_VW.dll` 34.0.0 (OE and OS copies identical, sha256 `0700df2d…`, **not Authenticode-signed**,
  consistent with the Rockway patch) embeds one DER cert: `CN=CA` self-signed RSA-2048,
  valid 2018-09-27..2046-02-12, serial `d909ffcf1d92a329` (presumably VW's VAS6154 trust anchor), at file offset `0x15ffa0`.
  It does **not** contain the RKW certs or their moduli, so the patch most likely relaxes
  certificate verification rather than adding the RKW CA **(verify)**.
- No unencrypted client private key (PEM or DER PKCS#1/#8/SEC1) found in the DLL.
- TLS library confirmed as **mbedTLS** (string `mbedtls::cert_verify_failed_category`).
- **The DLL supports TLS key logging:** strings `SslKeyLogFile` and `SSLKEYLOGFILE` next to the
  NSS key-log labels `CLIENT_HANDSHAKE_TRAFFIC_SECRET`, `SERVER_TRAFFIC_SECRET_0` etc. (offsets
  `0x168e78`–`0x169010`). If honoured, Wireshark can decrypt the 4500 channel. To be tested at the car
  with `tools\tls_capture.ps1` (sets the env var). `SslKeyLogFile` is probably also an ini key (section unknown).

### 3.2 Lock channel cmd 5 = set VCI clock

Layout after the 175-byte frame's length: cmd `00000005`, param `00000000`, **4 zero bytes**, then the time
(4 bytes BE). Note: `vnci_probe.py` in the 00b_tls run put the time 4 bytes too early (frame 5865); the VNCI
replied normally. Fixed in the probe afterwards (2026-11-30).
The 4 bytes in cmd 5 (frame 4423, `6b 0d 80 76`) are the laptop's **local** wall-clock time as
Unix seconds: `0x6b0d8076` = 2026-11-30 13:56:06 "UTC", while the frame was sent at 13:56:06 local (+02:00).
The trailing 4 bytes of the discovery request (frame 3617, `6b 0d 80 67` = 13:55:51) are the same clock.

## 4. VNCI identity and network (from existing PDU API logs, verify in capture)

- Seen by the driver as: `ModuleName='VAS6154A' SerialNumber='<serial>' PersonalVciID='00'`
  (`PDUAPI_VW_#2.log` (OE) lines 13–18, 2026-11-22).
  That entry shows `IP='192.168.13.69' ConnectionType='USB'`, so it may have been a USB connection, not WiFi **(verify)**.
- 2026-11-16 the laptop's WiFi had `192.168.100.36/24` (`PDUAPI_VW_#1.log` (OE) line 20).
  Possibly the VNCI hotspot subnet **(verify)**.
- Discovery: the driver sends to `255.255.255.255` (`PDUAPI_VW_#1.log` (OE) line 32), and
  `VAS6154-Static-Devices.ini` says device management uses **multicast**, with an optional
  static hostname/IP list (hostname format `VAS6154-<serial>`). Ports unknown.
- Driver timing parameters: `C:\Program Files (x86)\Volkswagen\VAS6154 Driver\VAS6154Driver.para`
  (lifesign every ~5 s, max 3 missed, IPv6 active).
- Hotspot SSID / security / default password: see section 6 (confirmed 2026-11-30).

## 6. Smoke capture 2026-11-30 (`captures\00_smoke\`)

Capture `00_smoke.pcapng` (WiFi + loopback), ODIS-E connect → module 17 ident → disconnect.
Capture clock and PDU API log clock agree to the millisecond.

Markers (frame / relative time): `start` 1 / 0.0 s, `connect` 3 / 0.03 s, `connected` 6785 / 126.0 s,
`open-17` 6799 / 126.8 s, `ident-17-done` 7476 / 155.0 s, `disconnect` 7478 / 155.3 s, `end` 8998 / 178.6 s.

### 6.1 Hotspot (`net_wlan.txt`, `net_ipconfig.txt`, `notes.txt`, frame 4469)

| Item | Value |
|---|---|
| SSID | `VAS6154-<serial>` (7-digit serial; real value in the research archive) |
| Security | WPA2-Personal, CCMP (AES), 2.4 GHz, 802.11n, channel 10 |
| Password | factory default `12345678` (owner confirmed it is the default; also returned in clear by the HTTP endpoint below) |
| VNCI IP | `192.168.61.54/24`, BSSID/MAC `<vnci-mac>` |
| Laptop IP | `192.168.61.240` via DHCP; **DHCP and DNS server = 192.168.61.54** |
| Default gateway | **none handed out**. Android `LinkProperties` will have no default-route gateway; use the DHCP server address or discovery instead |
| Country | `LT` |

Same IP after VNCI reboot: not yet tested (`09_reconnect`).

### 6.2 Ports on the VNCI

| Port | Proto | Purpose | Encrypted? |
|---|---|---|---|
| 6154 | UDP multicast | discovery | no |
| 6154 | TCP | lock / session keep-alive | no |
| 4500 | TCP | diagnostic channel (D-PDU API ↔ VCI) | **TLS 1.3** |
| 80 | TCP | HTTP `/ioctl/...` config interface | no |

### 6.3 Discovery (UDP, clear text)

- PC → `239.255.1.1:6154` (and IPv6 `ff14::c692:31ac` port 6154), 51-byte UDP, about every 0.5 s while
  searching, then every 5 s. Payload (frame 3617): 4-byte BE length `0x2b`, then
  `"VAS6154\0" "000\0" "<pc ip>\0"`, zero padding, 4 trailing bytes (`6b 0d 80 67`, meaning unknown).
- VNCI → `239.255.1.2:6154` from source port 49653, 167-byte UDP (frames 3625, 4436). Payload: length `0x9f`,
  `"VAS6154A100\0" "192.168.61.54/24\0" ... "0011\0" "<serial>\0" "00\0" "00\0"`, zero padding.
- After a client has locked the VCI (frame 4436, after the TCP 6154 lock) the status field changes
  `0011` → `1011`, and the reply also carries the locking client's IP `192.168.61.240` and its session ID
  `A70BFBC6`. So the VNCI advertises who owns it; **single-client** use is likely **(verify)**.

### 6.4 Lock channel, TCP 6154 (clear text, frames 4421–4426, 4612…, 8631–8632)

Fixed 175-byte messages: 4-byte BE length `0x000000af`, 4-byte command (response = command | `0x80000000`),
4 bytes, then zero-padded ASCII.

| Cmd | Request text | Response text |
|---|---|---|
| 0 | `LOCK REQUEST;SID=A70BFBC6` | `response: lock accepted` + `2` |
| 5 | binary `6b 0d 80 76` = set VCI clock (section 3.2) | empty |
| 3 | `REQUEST MODULES;SID=A70BFBC6` | `image=34.0r00-16207-3691&D-PDU-API=34.0.0` |
| 2 | `LOCK SIGN;SID=A70BFBC6`, every 5 s | `response: alive` |
| 1 | `LOCK RELEASE;SID=A70BFBC6` | `response: release` |

The SID is chosen by the PC (same value appears in discovery reply). Order: lock (79.64 s) → TLS on 4500 (79.65 s).

### 6.5 HTTP config interface (frames 4465–4469)

`GET http://192.168.61.54/ioctl/GetWlanSettings` (no authentication) returns
`Mode=WLAN.AP`, `WLAN.AP.SSID`, `WLAN.AP.PSK` (the hotspot password in clear), `WLAN.AP.Country`,
`WLAN.Inf.SSID` (client-mode SSID, unset `----YOUR_SSID----`), `WLAN.Inf.Enabled`.
So the VNCI also has a client ("Inf") mode. A matching `Set...` endpoint probably exists **(verify, do not call)**.

### 6.6 Loopback

`::1:6154` is the local `VAS6154App` (driver package) pushing device-status records to ODIS
(frames 3880–4434). Same fields as the discovery reply. Not needed for Android.
Port 9 traffic is our markers. The ~4000 DNS/ICMP frames are Windows failing name lookups
on the no-internet hotspot (noise).

### 6.7 UDS seen in the PDU API log (`PDUAPI_VW_#13.log`)

Clean UDS at the API level for the whole session, e.g. module 17: `22 F1 87` →
`62 F1 87 34 47 39 39 32 30 39 35 30 54 20` (`4G9920950T `) at lines 60171/60198,
`22 F1 89` → `62 F1 89 30 30 34 33` (`0043`) at 60202/60229. `10 03` at lines 28056, 40245, 44868, 58297.

## 5. Logs and traces

| Source | Path | Notes |
|---|---|---|
| D-PDU API log (ODIS-E) | `C:\ProgramData\Volkswagen\VW_D_PDU_API_OE\logs\PDUAPI_VW_#N.log` | 8 MB rotation, 50 files, deleted after 30 days |
| D-PDU API log (ODIS-S) | `C:\ProgramData\Volkswagen\VW_D_PDU_API_OS\logs\` | |
| D-PDU API config | `C:\ProgramData\Volkswagen\VW_D_PDU_API_{OE,OS}\PDUAPI_VW.ini` | `LogLevel` OFF/ERROR/API/INFO/DEBUG; `RemoteLogging` (firmware messages); `CanTrace` (writes `.asc`); `DoIPTrace` |
| ODIS-E logs | `C:\ProgramData\OE\log\` (`engine.log`, `ecf.log`, `mcdserverlog.log`), also `log-extended`, `trace_logs` | |
| ODIS LogHelper | `C:\Program Files\OE\loghelper\ODIS LogHelper.exe` | |
| VNCI manager log | `C:\Program Files (x86)\Rockway\VNCI 6154A Device Manager\VCIMngr.log` | |

**The D-PDU API log already contains clean UDS at the API level.** Existing logs have
`API` lines even though the ini says `LogLevel=INFO`. ODIS probably raises the level itself
**(verify)**. Requests appear as
`PDUStartComPrimitive ... CopType=PDU_COPT_SENDRECV` + `CopData=0x3E 0x00`, responses as
`PDU_IT_RESULT` + `DataBytes=...`. CAN IDs appear in the unique response ID table, e.g.
`CP_CanPhysReqId=0x713`, `CP_CanRespUSDTId=0x77D` (`PDUAPI_VW_#12.log` (OE) lines 1–19, 332–720).
This gives us the UDS sequences ODIS uses even though the WiFi traffic is encrypted.

## 7. TLS capture 2026-11-30 (`captures\00b_tls\`): decrypted

Run of `tools\tls_capture.ps1`: ODIS-E connect (automatic vehicle identification) → module 17 ident →
close ODIS → `vnci_probe.py`. Owner: everything worked (`notes.txt`).
Markers: `connect` frame 76 / 1.3 s, `connected` 3504 / 72.1 s, `open-17` 3506 / 72.2 s,
`ident-17-done` 4990 / 90.7 s, `disconnect` 4992 / 90.7 s, `odis-closed` 5852 / 101.3 s,
`probe` 5858 / 106.3 s, `probe-done` 6280 / 108.0 s.

### 7.1 TLS

- `odis_tls_keys.log` was written by ODIS (4 NSS lines: client/server handshake + traffic secrets).
  So the `SSLKEYLOGFILE` **environment variable works** for `PDUAPI_VW.dll`.
- ODIS session: TCP 49196 → 4500 (frames 2011 ClientHello … 2070 client Finished).
  Decrypted handshake: ServerHello, EncryptedExtensions, Certificate, CertificateVerify, Finished.
  **No CertificateRequest → no client certificate is used.**
- VNCI server certificate (`vnci_cert_0.der`, sha256 `80cbc316aa58f8be…`): `CN=localhost,O=PolarSSL,C=NL`,
  issued by `CN=PolarSSL Test CA,O=PolarSSL,C=NL`, RSA-2048, valid 2019-02-10..2029-02-10.
  This is the public mbedTLS test cert; it is **not** one of the RKW certs (section 3.1). The cert
  expires **2029-02-10**; an Android client must not reject it on date (pin by hash instead) **(note for Phase 3)**.
- Probe (`probe_log.txt`, TCP 49212, frames 5873–5969): Python `ssl`, no client cert, no verification,
  SNI `server` → handshake OK, TLS 1.3 `TLS_AES_256_GCM_SHA384`. The VNCI then **sent its greeting
  (cmd `0x0e`) unprompted**, same bytes as to ODIS. Lock sign/release worked after it.

### 7.1a Consequences for the Android app (TLS), discussed with owner 2026-11-30

- **No ODIS, VW DLL, key or certificate is needed on the phone.** Proven by `vnci_probe.py` (00b_tls):
  plain Python TLS, no client cert, VNCI accepted and sent its greeting. Key logging was only for
  observing ODIS.
- Server cert = public mbedTLS test cert, already expired-proofing needed (expires 2029-02-10): verify by
  **fingerprint only**, ignore validity dates and hostname. SNI `server` like ODIS.
- Do not hard-code one fingerprint: the Rockway folder ships a newer RKW cert pair (`*_b.pem`, 2026), so
  other firmware may present another cert. Plan: **trust on first use** per adapter serial (from discovery),
  warn if it changes.
- Google Play flags `X509TrustManager`s that accept everything; a fingerprint-checking one is acceptable.
- Only this unit (VNCI 6154A, serial <serial>, image 34.0r00-16207-3691) is tested. Other clones / firmware /
  a genuine VAS 6154A (VW-CA server cert, client auth unknown) need their own probe.

### 7.2 Framing inside TLS (TCP 4500)

Every message: **4-byte big-endian length (of what follows)**, then **1 command byte**; a response
uses `command | 0x80`. Several messages can share a TLS record and one can span records.
Examples (frames): `00 00 00 0c | 06 ff ff 05 00 00 00 00 00 00 00 00` (2136) →
`00 00 00 10 | 86 ff ff 05 00 00 00 00 00 00 2e 7d 00 00 00 04` (2137).

### 7.3 Commands seen (meaning inferred by matching the PDU API log; **verify** details)

| Cmd (→ VNCI) | Reply | Meaning | Evidence |
|---|---|---|---|
| — | `0e` | VCI greeting, sent unprompted right after TLS; TLV-like, contains `IR14690C`, `IR12548J` (firmware/part IDs?) | 2071 (ODIS), probe |
| `06` | `86` | **PDUIoCtl**; byte 3 = IOCTL CommandId of the PDU API (`05` READ_VBATT → `2e7d` = 11 901 mV; `10` READ_IGNITION_SENSE_STATE → 1; `13` GET_WLAN_STATUS → `64 … ff ff ff d5` (RSSI −43); also `83`, `85`, `86` at start) | 2072–2098, log #13 lines 60152–60168 (smoke) |
| `10` | `90` | create ComLogicalLink (`10 ff ff 06 0e 00…02`) | 2153 |
| `12` | `92` | set ComParams for the link: big block with CAN IDs (e.g. `00 00 07 e0` / `00 00 07 e8`), baud `0007a120` = 500 000, timings (`0x3e80`, `0x07d0`, …) | 2155 |
| `05` | — | ComParam update within a primitive (same layout as part of `12`) | 2412 |
| `02` | `04`, `03` | **PDUStartComPrimitive**; `04` = status events, `03` = result data | below |
| `13` | `93` | disconnect link | 2288 |
| `11` | `91` | destroy link | 2300 |

### 7.3a Links and CAN IDs

- Bytes 1–2 of `02/03/04/05/11/12/13` and of the `90` reply = **link handle** assigned by the VNCI
  (`00 00`, `00 01`, `00 02`, `00 c8` seen; reused after `11` destroy).
- `12` SetComParams contains the link's CAN ID table as entries `00 05 <req ID, 4 B> 00 05 <resp ID, 4 B>`
  (byte 22 = entry count?). Physical links have one pair: engine 0x7E0/0x7E8 (frame 2155), instruments
  **0x714/0x77E** (2897, 4358), gateway **0x710/0x77A** (2949), 0x773/0x7DD (3026).
- Frame 2336 is a 1711-byte functional link carrying ODIS's whole table of module ID pairs for this car
  (e.g. 0x713/0x77D, 0x715/0x77F, 0x7E1/0x7E9, 0x76D/0x7D7, …). Useful reference for the module list.
- Link `00 c8` (frame 2983, 286 bytes) has a different layout (no ID pairs found); purpose unknown.

### 7.4 UDS inside `02` / `03` (offsets in the message, command byte = offset 0)

- `02` request: bytes 1–6 = primitive handle (hCoP, increments: `…60`, `…61`, …), byte 20 =
  CopType low byte (`01` STARTCOMM, `02` STOPCOMM, `04` SENDRECV = ISO 22900-2 `0x8001/2/4`),
  bytes 21–24 = UDS length, bytes 30… = **UDS request bytes**, then the expected-response
  mask/pattern table (e.g. `ff 62` positive, `ff 7f ff 22` negative), same as in the log's CopCtrlData.
  Byte 19 is `01` on the first requests after link setup, `00` later (meaning unknown).
- `03` result: bytes 1–6 = hCoP, 15–18 and 19–22 = timestamps, 25–28 = **CAN response ID**,
  31–34 = UDS length, 35… = **UDS response bytes**.
- `04` status: hCoP + 4-byte timestamp + `00 c9` (executing), then hCoP + `ff ff ff ff 00 00` (finished).
- Example, module 17: frame 4540 `02 … 68 … 22 f1 87` → frame 4544 `03 … 68 … 00 00 07 7e … 00 0e 62 f1 87 34 47 39 39 32 30 39 35 30 54 20` (`4G9920950T `).

### 7.5 What ODIS does (UDS, from the decrypted stream)

- On connect it reads the engine (resp ID 0x7E8): `3E 00`, `22 F1 9E`, `22 F1 A2`, `22 F1 90` (VIN).
- Functional request `22 2A 2F` answered by 0x7DD and 0x7BE (frames 2488–2494).
- Gateway (resp ID **0x77A**): `22 2A 2A` returns a byte list `01 02 03 03 04 05 06 08 09 0E 10 11 13 8B 34 15 16 17 17 18 19 1B …`.
  This looks like the **installation list (module addresses)**: **candidate, verify**. Also `22 04 A3`, `22 2A 26`, `22 2A 28`,
  `22 2A 29` (one status byte per entry?), `22 2A 2B` → NRC 31 (frames 2985–3017).
- 0x7DD (system name `EV_MUHig6C3Gen2HBAS`, MMI main unit?) similar reads.
- Module 17 (resp **0x77E**): `3E 00`, `22 F1 9E`, `22 F1 A2`, `10 03` → `50 03 00 32 01 f4`
  (P2 = 50 ms, P2* = 500×10 ms), then ident `22` F187 F189 F191 F1A3 F19E F1A2 F1A0 F1A1 F1AA F1DF
  F197 F17C F18C F1AB F1A4 F1E0 0600 F1A5 F17B 0606 (frames 4361–4930).
- On leaving: `10 01` to 0x77E, 0x77A, 0x7DD, then STOPCOMM.
- No `14`, `27`, `31`, `2F`, `28`, `85` anywhere in this capture.

### 7.5a Gateway installation list and fault summary (fault bit confirmed by owner 2026-11-30)

Owner confirmed both flagged modules really have stored DTCs: 0x36 (Component Protection) and 0x5F
(after a recent software install from SD card). Still to confirm: no other module shows "Event" in ODIS.

Gateway 0x710/0x77A, frames 2985–3014 (00b_tls, 14:27):
- `22 2A 2A` → 82 bytes = **diagnostic addresses** (some repeat: 03, 17, 5F, 14, 8C), then zero padding.
- `22 2A 26` (and `22 04 A3`, same bytes) → 12-byte bitmask, **one bit per list entry, MSB first** =
  **module installed**: 38 set. Installed: 01 02 03 03 04 05 08 09 10 13 8B 34 15 16 17 19 20 28 36 3C 42
  46 52 53 55 85 62 69 6C 6D 72 3B 8F 90 AC 44 8E 5F.
- `22 2A 28` → same-size bitmask = **module has a stored fault ("event")**: set for **0x36** (entry 28) and
  **0x5F** (entry 77). 0x36 = driver seat, which the owner knows has a permanent Component Protection DTC.
  That match supports MSB-first order; LSB-first would give 0x30/0xC2, which fits nothing known.
- `22 2A 29` → one byte per entry, values 0–3, meaning unknown (protocol/bus type?).
- 0x62 (door rear left; owner reports soft-close trouble) is installed with **no** fault bit.
- Analysis script prototype: scratch `gw_list.py` (to be folded into the `vag` layer later).
- To confirm: compare with ODIS's module list (Event / OK) in the `01_connect` capture; read DTCs on
  36, 5F and 62 in `04_dtc_read`.

### 7.6 SAFETY: ODIS writes to the car

ODIS-E sends **WriteDataByIdentifier** after `10 03` on every module it opens, and the module accepts:
`2E F1 98 11 11 11 11 11 11` (repair-shop code / tester ID) → `6E F1 98`, and
`2E F1 99 26 11 30` (date 2026-11-30, BCD) → `6E F1 99`.
Seen for 0x77A, 0x7DD, 0x77E (frames 2926–2932, 2973–2979, 3049–3058, 4525–4531), and in the smoke test's
PDU log too (`00_smoke\logs\pduapi_oe\PDUAPI_VW_#13.log`, 13:56:33, 13:56:35, 13:56:36, 13:57:07).
Not sent by our tools. **Our client and app must never send `2E`.** When we replay ODIS
sequences we must filter it out.

## 8. Phase 1 capture 2026-11-30 (`captures\01_phase1_all\`)

One continuous capture, 15:23–15:44, three ODIS TLS sessions (main; after VNCI replug; ignition-off
connect), all decrypted (`all_tls_keys.log`, 3 sessions). Timelines: `timeline_uds.txt`, `timeline_all.txt`.
All 12 scenarios ran (notes.txt). Owner answers (notes.txt): ODIS shows "Event" on **36 and 5F**, **37**
control units listed; no fault details view found; ident-all available; clear done on **36**; erase-all done.
Battery 11.1–12.0 V (engine off).

### 8.1 Gateway summary confirmed

ODIS's "Event" modules (36, 5F) = exactly the `22 2A 28` bits (section 7.5a). The bits did not change
after the clears (59.9 s, 889.8 s, 971.9 s): both faults are active.

### 8.2 The modules of this car (37, matches ODIS's count; `analysis\modules.txt`)

UDS on CAN (27), request/response ID, system name (F197), component (F1AA):
`70A/774` PARKHILFE J791 · `710/77A` gateway J533 · `712/77C` RCEPS J500 · `713/77D` ESP9 J104 ·
`714/77E` instruments J285 · `715/77F` airbag J234 · `71A/784` KLIMA FOND E265 · `721/78B` SARA J849 ·
`723/78D` HDSG · `726/790` DPC J852 · `72A/794` SCR J880 · `746/7B0` KLIMA 4 ZONEN J255 ·
`747/7B1` trailer J345 · `74E/7B8` SWA master J769 · `752/7BC` EPB-4 · `754/7BE` MxB J745 ·
`755/7BF` air suspension J197 · `756/7C0` + `757/7C1` ACC3 J428 · `758/7C2` BV J851 · `75E/7C8` RGS-VL J854 ·
`75F/7C9` RGS-VR J855 · `769/7D3` RVC J772 · `76F/7D9` amplifier J525 · `773/7DD` MMI MU J794 (address 5F) ·
`7E0/7E8` engine 3.0 TDI J623 · `7E1/7E9` gearbox J217.

**TP2.0 (10 links, 9 ECUs)**, by TP2.0 destination byte (SetComParams offset 128 and 285), reply CAN IDs 0x300–0x303:
`0x16` FLA J844 · `0x20` BCM1 J519 · `0x21` and `0x31` BCM2 J393 · `0x22` door front left J386 ·
`0x23` door front right J387 · `0x24` **door rear left J388** · `0x25` door rear right J389 ·
`0x26` **driver memory seat J136 (address 36)** · `0x2A` steering column J527.
(Dest 0x1C, 0x43, 0x49, 0x4D, 0x53 were tried by ODIS and got no answer: not installed.)

### 8.3 TP2.0 modules (CLAUDE.md said: note and ask the owner)

The VNCI does the TP2.0 transport itself: ODIS only sends a different SetComParams (protocol `0x65`
instead of `0xa3`, setup 286 bytes, destination byte) and then normal `02` primitives. On top, these
ECUs speak a **KWP2000/UDS mix**:
- identification with `22` and VW DIDs, several DIDs in one request
  (`22 F1 87 F1 89 F1 91 F1 A3 F1 A5 F1 DF` → one `62` with all of them);
- faults with **KWP2000**: `18 02 FF 00` (readDTCByStatus) → `58 <count> {DTC 2 B, status 1 B}…`;
  `12 00 04 <DTC 2 B>` freeze frame → `52 …`; clear `14 FF 00` → `54 FF 00`;
- also `1A 9B` (→ NRC 11), `21 50`, `31 B8 00 00` (→ `71 B8 …` list), `82` at the end (KWP stopCommunication);
- link events: `1770` when a TP2.0 channel ends, `17e1` channel error (handle `fffffffe`).
**Owner decision 2026-11-30: support them in v1.** Cost is small, since the VNCI does TP2.0; we need the
setup block (destination byte per module) and the KWP DTC format. Open: how the destination byte maps
to the ODIS module address (seat: address 36 = dest 0x26; doors 0x22–0x25), to be worked out from the
captures / gateway list.

### 8.4 DTCs and clearing (UDS)

- ODIS reads: `19 02 04` then `19 02 08` (status masks pending / confirmed), then for each DTC
  `19 06 <DTC 3 B> FF` (all extended data records). Reply `59 02 <availability mask> {DTC 3 B, status}…`.
  Modules without faults: `59 02 19`, `59 02 99` or `59 02 FF` (mask only).
- 5F (MMI J794): **DTC `00 06 13`, status `09`** (testFailed + confirmed) (frames 7955, 17956).
  Extended data `59 06 00 06 13 09 01 06 01 02 48 05 …` contains ASCII text (`MBose6416A_P/VDB`…).
- 36 (seat J136, KWP): **DTCs `08 2F` status `60`, `0D 04` status `65`** (frames 6909, 10488, 19424).
- Clear one module (scenario 05, seat): `14 FF 00` → `54 FF 00` (frame 11151); re-read: both DTCs back.
- Erase all (07b): functional `14 FF FF FF` on the 48-ID functional link (frame 16117), ~30 modules answered `54`;
  then per-module `14 FF FF FF` / `14 FF 00`; plus **OBD mode `04`** on a 7-ID functional link → `44` from
  7E8, 7E9, 794 (frames 16053–16058) = emissions DTCs and readiness cleared. Afterwards 36 and 5F faults
  returned at once (active).
- 07_full_scan step produced no traffic (ODIS did not scan then); the erase-all re-read and 07c ident-all
  read DTCs of all modules instead.

### 8.5 Other ODIS writes / routines seen (ODIS's own behaviour, not ours)

- `2E F1 98` / `2E F1 99` on every UDS module ODIS opened (as before).
- Engine (03_ident_01): `31 01 02 53 01 01` and `31 01 02 53 00 01` (RoutineControl 0x0253) → both
  NRC `13` (rejected, nothing ran). Frames in 146–160 s.
- `31 B8 00 00` on TP2.0 modules (KWP, returns a list; read-type).
Our tools/app must not send `2E`, `31` (except if the owner approves a specific case), or OBD `04`.

### 8.6 Errors, timeouts, disconnects

- **No response**: VNCI retries (status `00c9` repeated ~300 ms apart) then status event **`0133`**
  (e.g. engine `3E 00` with ignition off, frame 35190; functional `22 F1 B5`, frame 35430).
- **Not installed module** (08a): ODIS refuses to select it; nothing sent.
- **Ignition**: IOCTL `0x10` READ_IGNITION_SENSE_STATE goes 1→0 at 653 s, 0→1 at 683 s (08b) and 963/1079 s (08d).
  Module 17 still answered with ignition off (08b).
- **Connect with ignition off** (08d): ODIS connected, read many modules (some answered); after ignition on
  it hung at "12 of 37": its last two requests (`19 02 04` to 0x7D3 and 0x794, frames 41684/41688) got no
  status at all from the VNCI; right before, the VNCI sent an **empty message** (length 0, frame 41677),
  then ODIS sent an empty message every 5 s (VNCI echoed) and stopped its 3-s IOCTL polling. Cause unknown
  (VNCI or ODIS stuck). **App: per-request timeout, then close/recreate the link or reconnect.**
- **VNCI unplugged mid-session** (08c): last VNCI data 762.19 s; TCP retransmissions 765.2–766.3 s; ODIS showed
  "communication with vehicle interrupted". After replug: DHCP ACK 838.5 s, **same IP 192.168.61.54**,
  reachable after ~22 s (notes.txt); discovery reply source port changed (49653 → 64436). New lock + TLS OK.
- Keep-alive: ODIS polls IOCTLs `05`/`10`/`13` every ~3 s. During 70 s idle on module 17 ODIS sent only one
  `3E 00`; the SetComParams block contains `3E 80` with an enable flag, so the **VNCI probably sends tester
  present itself** (verify; we cannot see the CAN side).

## 9. Full message analysis on the Mac (2026-11-30, Milestone 1)

Source: `captures/01_phase1_all/messages.jsonl` and `captures/00b_tls/messages.jsonl` (every decrypted
message in full, from `tools/decode.py --jsonl`). The resulting layouts are written up in
[PROTOCOL.md](PROTOCOL.md); the new facts:

- **CreateLink last byte = link type**: `02` ISO-TP (97 links), `64` TP2.0 (38), `11` OBD (1, frame 16071,
  handle `0x0142`). **Link `00 c8` (section 7.3a) is simply the first TP2.0 link**: TP2.0 handles start at 200.
- **SetComParams is a template.** All 89 physical ISO-TP blocks (325 bytes) are identical except the link
  handle, request ID (309–312), response ID (315–318) and, twice, a timeout at 65–68. All 38 TP2.0 blocks
  (286 bytes) are identical except the handle and the destination byte (128 and 285). Protocol at 3–6:
  `0xA3` ISO-TP, `0x65` TP2.0, `0x2D` OBD. Entry count at 19–22.
- CAN ID table entries are 22 bytes; ID type `0x0005` = 11-bit, `0x0007` = 29-bit. 29-bit IDs
  `0x17FC00A8/0x17FE00A8` and `…A7` appear in ODIS's functional table (frame 1695): VW extended addressing.
- **Primitive layout corrected** (section 7.4 said bytes 1–6 = hCoP): bytes 1–2 = link, **3–6 = hCoP**,
  11–14 / 15–18 = send / receive cycles, 26–29 = number of expected responses. Expected-response entries:
  type (1), acceptance ID (4), mask byte count (4), unique-ID count (4), then mask/pattern **interleaved**
  (frame 2916: `ff 7e` positive, `ff 7f ff 3e` negative). TP2.0 primitives use 2 entries with no mask bytes.
- **Result byte 11–14 = acceptance ID of the matched entry**: 0 for positive, 1 for a negative response
  (frame 3033, `7f 22 31`).
- KWP `82` StopCommunication is sent as the data of a **STOPCOMM** primitive on TP2.0 links (26 times),
  answered `C2`. The VNCI never passed a `7F xx 78` (response pending) to ODIS in either capture.
- Status codes seen in total: `00c9` 2185, finished 2177, `1770` 10, `0133` 2, `17e1` 1.
- Lock request parameter = `15000` (`0x3A98`) in all three ODIS sessions; other lock commands use 0.
- IoCtl reply: value at offset 8, value size at 12; `GET_WLAN_STATUS` reply is 20 bytes with signed RSSI
  at 16. IoCtl `83` carries the client time at offset 4.
- **Gateway `22 2A 29` is probably the bus segment, not the protocol.** Segment 2 = the 9 TP2.0 modules
  (09, 16, 20, 36, 42, 46, 52, 62, 72) **plus** UDS modules 05, 10, 3C, 69. Segment 1 = most UDS modules,
  0 = 04, 19 (and 17, not installed?), 3 = 6C. So the app cannot pick UDS vs TP2.0 from the gateway list.
- **TP2.0 destination ↔ address on this car** (FINDINGS 8.2 names + gateway addresses): 09→`20`,
  46→`21`/`31`, 42→`22`, 52→`23`, 62→`24`, 72→`25`, 36→`26`, 16→`2A`, 20→`16` **(verify 16/20/46)**.
- `tools/decode.py` now names KWP services on TP2.0 links (by the link's protocol byte), labels TP2.0
  links `TP2.0 dest XX`, decides request/response by direction (fixes `82`), and names OBD `04`. Remaining
  "NOT READ-ONLY" in 01_phase1_all: only ODIS's `2E F1 98/99` (25), `31 B8` (13), `31 01` (2), OBD `04` (1).
  Archive timelines regenerated with these labels.

### 9.1 Module discovery from the car (owner decision 2026-11-30: discovery + gateway list + helper table)

- **Functional `3E 00`** (01_phase1_all frame 16101, ODIS's erase-all sequence, 64-entry functional link) was
  answered by **26 of the 27 UDS modules** (all but 0x7D9, amplifier J525): `774 77A 77C 77D 77E 77F 784 78B 78D
  790 794 7B0 7B1 7B8 7BC 7BE 7BF 7C0 7C1 7C2 7C8 7C9 7D3 7DD 7E8 7E9` (timeline_all lines 2235–2264).
  The functional `14 FF FF FF` right after it got `54` from the same set minus 0x794, 0x7E8, 0x7E9, plus TP2.0 0x300.
- **Response ID = request ID + 0x6A** for all 25 non-OBD UDS modules of the A6 (0x714/0x77E …);
  engine and gearbox use OBD pairs 0x7E0/0x7E8, 0x7E1/0x7E9.
- **`22 2A 2F` returns the module's own diagnostic address**, but only 0x7DD (`5F`) and 0x7BE (`55`)
  answered it (00b_tls frames 2491/2493, 01_phase1_all 1383/1385). No other DID read by ODIS maps
  CAN ID → address. All 27 UDS modules answered `F197`, `F1AA`, `F187`, `F189`, `F191`, `F1A3`, `F19E`, `F1A2`, `F1AB`, `F1DF`.
- **Functional ComParams = the physical ISO-TP header with two changes**: entry count (19–22) and offset 186
  `01` → `02`; then *n* 22-byte entries (545 = 303 + 11×22, 1711 = 303 + 64×22). The 457-byte OBD-style
  functional block also differs in timings (25–42).
- ODIS's 64-entry table (frame 1370): 48 × 11-bit (type `0005`, incl. IDs of modules this car lacks, e.g.
  0x764, 0x71C, 0x719, 0x742, 0x767, 0x76D), 14 × 29-bit (type `0007`, `0x17FC16xx`/`0x17FE16xx`,
  `0x17FC00A7/A8`) and 2 × type `6B0D` / `6C0D` with 0x728/0x792: probably ISO-TP **extended addressing**
  with address byte 0x6B / 0x6C **(verify)**. So the entry "type" is `<ext. address><format>`.

### 9.2 `:core` encoders checked against ODIS (2026-11-30, offline)

A throwaway JShell check (not a test file) built messages with `:core` and compared them with ODIS's bytes
from `01_phase1_all/messages.jsonl`: **identical** for SetComParams 0x714/0x77E (frame 2894), the 64-entry
functional block (1370), physical STARTCOMM (2912), functional STARTCOMM (16097) and functional `3E 00`
(16101). Physical `3E 00` (2916) and `22 F1 A2` (2920) differ only in **byte 19**.
Byte 19 on physical links: ODIS sets `1` only on its identification probe requests right after link setup
(`3E 00`, `22 F19E`, `22 F1A2`, `10 03`) and `0` on all following ident and DTC reads (e.g. 34 module ident
sequences: `1:3e00 1:22f19e 1:22f1a2 0:22f187 0:22f189 …`). Meaning still unknown; `:core` sends `0`
(ODIS's value for the reads we do) and `1` only on functional SENDRECV (as ODIS).

## 10. First contact with `:cli` (2026-11-30 18:34, Mac on the VNCI hotspot, A6 ignition on)

Wire logs: `faultline/logs/faultline-20261130-1834*.log` (git-ignored). **Milestone 2 passed without ODIS.**
- `info`: lock, TLS 1.3 (cert sha256 `80cbc316…173e` = the known test cert), `0E` greeting (same 56 bytes as to
  ODIS), IoCtls `05`/`10`/`13`: battery 14.35 V (owner: engine was running), ignition on, RSSI −34 dBm.
  **The start-up IoCtls `83`/`85`/`86` are not needed** (`--odis-startup` was not used).
- `ident` (0x714/0x77E): `10 03` → `50 03 00 32 01 f4`; all 20 DIDs answered with the same values ODIS read.
- `scan` (functional `3E 00`, ODIS's 64-entry table): **27 responses = all 27 UDS modules**, including amplifier
  0x7D9, which did not answer in ODIS's capture.
- `scan --names`: every module answered `F197` (names as in FINDINGS 8.2); `2A2F` (own address) only from
  0x7BE (`55`) and 0x7DD (`5F`), as in ODIS's capture.
- `find-vci`: discovery reply on `en0` as documented in PROTOCOL 3 (status `0011` = free).
- 138 primitives in total, every one `00c9` then finished; no `0133`, no TP2.0 codes, no empty messages.
  Timing: 20 ident reads ≈ 2 s; open link + 2 reads × 27 modules ≈ 3.5 s.

### 10.1 ODIS's own address book (from `captures/01_phase1_all/logs/odis_oe_log/engine.log`)

- `VehicleBusAddressesSingleton.addBusAddresses` (15:40:06.207, and again 15:40:07.706) logs
  **`funcRequAddress=…IsoTp{700 11-Bit Normal Addressing}`**: a functional request is **one CAN frame to 0x700**.
  The 0x700 is also in the ComParam header (`00 00 07 00` at offset 220). So the ID table in a functional
  SetComParams only says which responses to accept; **a broader table does not transmit on more IDs**.
- The same log entry lists **64 base variants → physical request/response IDs** (e.g. `BV_DashBoardUDS → 714/77E`),
  including 14 × 29-bit (`17FC…/17FE…`) and 2 × extended addressing (`728.6B/792.6B`, `728.6C/792.6C`,
  confirming the `6B0D`/`6C0D` entry types of FINDINGS 9.1).
- ODIS also logs its module catalogue: `EcuInformation(5-Baud-Address=0017 … ShortName='DashBoard' …)`
  (1159 entries). Joining ShortName with `BV_<ShortName>UDS` gives **diagnostic address → CAN IDs for all 64**
  (e.g. 17 → 714/77E, 5F → 773/7DD, 55 → 754/7BE). This is the source of `:core`'s MLB address table
  (facts only: address and IDs; names written by us; the catalogue itself is not copied).
- TP2.0: ODIS logs `BusAddresses nicht unterstützt` for `PR_KWP2000OnTP20` links, so no destination table.
  Matching TP2.0 SetComParams to ODIS link names by timestamp failed: the copied engine.log starts at 15:40:05,
  after most TP2.0 links. Older rotated logs (`C:\ProgramData\OE\log\`) might cover it (optional). Otherwise
  each TP2.0 module's own `F197`/`F1AA` identifies it.

## 11. Milestone 3 steps 1–3 at the car (2026-11-30 18:55, engine running)

Wire logs `faultline/logs/faultline-20261130-1855*.log`, `…1856*.log`.
- **5F (MMI, UDS)**: `00 06 13` status `09` (testFailed, confirmed) as in Phase 1, plus **`00 1A 0B` status `08`**
  (confirmed, not currently failing; not in the Phase 1 capture). `19 06` extended data for both read fine.
  **Slow answer:** in the first run 5F answered `19 02 04` only after **11.3 s** (`59 02 19`, nothing pending):
  the VNCI waits by itself (response pending) and our 10 s client timeout gave up first ("no one waits for
  hCoP 11" in the log). Client timeout raised to 30 s. 17: no faults.
- **36 (seat, TP2.0 0x26)**: ident via single `22` reads works (`MEM-FS`, `J136`, part `4G8959760`, coding 0600);
  faults `08 2F` status `60` and `0D 04` status `65`, as ODIS read them.
- **All 9 TP2.0 destinations confirmed by the modules' own F197/F1AA**: 09→`20` (BCM1 J519), 16→`2A`
  (Lenks.Modul J527), 20→`16` (FLA J844), 36→`26` (MEM-FS J136), 42→`22` (TSG FA J386), 46→`21` (BCM2 J393),
  52→`23` (TSG BF J387), 62→`24` (TSG HL J388), 72→`25` (TSG HR J389). STOPCOMM with `82` closed every channel.
- `modules`: gateway lists 77 addresses (with repeats), **37 installed = ODIS's count**: 26 UDS modules matched
  by the address table + 9 TP2.0 + **04 and 05, not reached yet**. 05 is probably Kessy inside BCM2 J393 on
  TP2.0 `0x31` (ODIS opened 0x31, it answered as J393; ODIS log names `BV_KessyKWP2000CAN20`) **(verify)**.
  0x7D9 (47 amplifier) answers `3E 00` but the gateway does **not** list 47 as installed.
- `scan --wide`: the VNCI accepted a **141-entry** functional table; same 27 responders, so no other UDS module
  on this car.

## 12. How ODIS clears one module (01_phase1_all, erase-all scenario 07b)

- 5F (UDS, 0x773): link opened with `3E 00`, `22 F19E`, `22 F1A2`, other reads, **no `10 03`**, then
  `14 FF FF FF` (frame 16394) → `54` after **2.2 s** (16422). So the clear works in the default session.
- 36 (TP2.0 0x26): `14 FF 00` → `54 FF 00` (frames 11151/11154 in scenario 05, 16411/16413 in 07b).
- Functional `14 FF FF FF` on the 48-ID link answered `54` by 23 modules within 2.6 s (frames 16117–16300).
  Faultline does not use the functional clear (one module at a time only).

## 13. First app session at the car (2026-12-01 12:09–12:14, Pixel 10a, app session logs on the phone)

Evidence: the phone's `files/logs/20261201-120952.log` and `20261201-121234.log` (kept outside the repo; they contain the VIN).

- **Module 62 (door rear left J388, TP2.0 dest 0x24) hangs the VNCI**, reproduced twice. The app read its faults
  (`18 02 FF 00` → `58 00`), closed the channel (`82` → `C2`, `13`, `11`) and at once reopened it for
  identification. STARTCOMM finished; `22 F1 87` got status `00c9` (executing) and then **nothing** (no result, no
  final status, no `0133`). Each following request on that link hung the same way (30 s client timeout each). After the
  session ended the VNCI stopped answering entirely: the next connect timed out on TCP 6154, the one after got
  "lock accepted" but no reply to REQUEST MODULES. **Only unplugging the VNCI recovered it.**
- 46 and 52 (also TP2.0) went through the same close → reopen → `22 F1 87` without trouble, so it is specific to 62
  (the owner reports soft-close trouble on that door).
- ODIS reads 62 without trouble (`01_phase1_all` timeline lines 1375–1460): **one channel** for `1A 9B` (→ NRC 11),
  the batched `22 F1 87 F1 89 F1 91 F1 A3 F1 A5 F1 DF` (answer in ~1 s, from CAN 0x301), single DIDs, then
  `18 02 FF 00`; `82` only at the end; it reopened 62 at the earliest ~22 s later.
- The first session (12:09:08) stalled on the functional SetComParams (`12`, 64 IDs; the CLI got `92` in ~40 ms): most
  likely the VNCI was still hung from the owner's earlier session with the previous app build (no file log then).
- **Changes made:** one channel per module (identification then faults, like ODIS); after a request gets no final
  status the link is marked stalled and no more requests are sent on it; TP2.0 request timeout 10 s (UDS stays 30 s);
  clear re-reads the faults on the same channel; identification during the scan is optional (setting, default off).
- **Also changed:** TP2.0 identification now uses ODIS's batched `22 F1 87 F1 89 F1 91 F1 A3 F1 A5 F1 DF` (split by
  the lengths seen in the capture: 11/4/11/3/6/1), then `F197 F1AA F18C F17C 0600` singly; if the batch is refused,
  the six are read singly. `1A 9B` and `31 B8 00 00` (a routine: forbidden) are not sent.
- **Open:** does 62 hang because of the immediate reopen (test: wait a few seconds) or because of single-DID `22 F1 87`
  (test: ODIS's batched request)? What makes the VNCI recover without a power cycle?

## 14. App at the car with the fixes (2026-12-01 13:01–13:03, engine off, app session log `20261201-130107.log` on the phone)

- **Scan:** gateway list 37 installed, 27 UDS modules answered `3E 00`; faults of all 37 modules (+ amplifier 47)
  read in **~11 s** (identification off), no errors, no hang. 62 read fine on one channel.
- **62 identification with ODIS's batched request works:** `22 F1 87 F1 89 F1 91 F1 A3 F1 A5 F1 DF` → one `62 …`
  after 1.2 s (`4G8959795H `, `0507`, `4G8959795F `, `H03`, …), then `F197` "TSG HL", `F1AA` "J388", `F18C`,
  `F17C`, `0600` singly, `82` → `C2`. So the 12:10 hang came from the close → immediate reopen and/or the single-DID
  `22 F1 87`; with one channel + batch it does not happen. (Which of the two is not isolated; not needed now.)
- **Address 05 = TP2.0 0x31 confirmed:** answers faults (0) and identification: `4H0907064FN`, "BCM2 2.0", **J393**
  (the comfort module, same ECU as 46 on 0x21; Kessy lives inside J393 on the C7). AddressBook evidence can become
  CAPTURED. Address 04 is still not in any table (shown "Unknown module", not reached).
- **First clears through our own code (Milestone 3.4 passed):**
  - **5F** (UDS): faults `00 06 13` (09) and `00 1A 0B` (08); `14 FF FF FF` → `54` (2 s), re-read on the same
    channel `59 02 19` = **no faults**; both stayed cleared.
  - **36** driver seat (TP2.0/KWP): faults `08 2F` (02095 Component Protection, status 60) and `0D 04` (03332, 65/25);
    `14 FF 00` → `54 FF 00`, immediate re-read 0 faults; **02095 came back** within 4 s (`58 01 08 2F 60`) as expected
    (Component Protection is still active), 03332 stayed cleared.
- Garage saved the scan with both clear events and the log file name.

## 15. KWP DTC status byte (owner's observation 2026-12-01, driver seat 36)

Read with `18 02 FF 00` (app session `20261201-130107.log`): `58 02 08 2F 60 0D 04 65`, later `… 0D 04 25`.
- 03332 (`0D 04`, seat height adjustment limits missing) was `65`; the owner ran the seat fully up and down; then `25`.
- 02095 (`08 2F`, Component Protection, still active) is `60` every time, and returned at once after the clear.

This fits ISO 14230-3 statusOfDTC: **bits 5–6 = storage state** (`11` present at the time of the request,
`10` maturing/intermittent, `01` stored, not present now), bit 7 = warning lamp, low bits = fault symptom
(VW's "fault type" number: here 0 and 5). So `65` = active / type 5, `25` = stored / type 5, `60` = active / type 0.
Not confirmed: whether bit 4 is part of the fault type or "test not complete" (no value with bit 4 set seen yet).

Fault type texts (2026-12-01): types 0–15 from a list the owner supplied and approved for the repo, kept in
`Dtc.KWP_FAULT_TYPES` in our own words. Seen on the car so far (type number given by the owner's tool next to the fault):

| Type | Meaning | Seen on |
|---|---|---|
| 4 | no signal or communication | 03207, drive select (Charisma) switch module |
| 5 | basic setting or adaptation missing or wrong | 03332, seat height motor (36); matches our status 25 / 65 |
| 8 | signal not plausible | 03313, seat fore/aft sensor (36) |
| 9 | open circuit or short to ground | 02615, fuel filler flap lock |
| 11 | open circuit | 00870, bass speaker front left R21 (tool showed "Intermittent", which is the state bits) |
| 12 | electrical fault in the circuit | 02123, door warning / entry light (tool showed "Intermittent") |

The list stops at 15, which hints that bit 4 is not part of the fault type (ISO 14230-3: "test not complete");
still unconfirmed. A status with bit 4 set would show "type 16" or higher, without text.
The fault-type number → text table is not on the Ross-Tech wiki (only the texts, without numbers); the owner
supplied it. Keep checking new types against the owner's tool output.

## 16. UDS fault codes are VAG numbers, not SAE codes (2026-12-01)

**Finding:** VAG modules report a UDS fault as three bytes that form **one number** (VAG's fault number), not
an SAE J2012 code (2 bytes) plus a failure-type byte. Tools show it in decimal: VCDS without leading zeros
("1555"), fault lists with 6 digits ("001555"). The P/B/C/U code that VCDS and ODIS print next to it comes from
VAG's own data and **cannot be worked out from the bytes**.

Evidence:
- 5F (MMI) `00 06 13` status `09` (sections 7, 11, 14) = `0x000613` = **1555**. VCDS prints this fault as
  "1555 - Check Software Version Management B201A 00" (forum scan logs; vag-coding.net "Fix Error 1555 / B201A";
  Ross-Tech wiki page B201A). The owner confirms the MMI should have exactly this fault: he installed an MMI
  update from SD card without the version check. Read the old way, the bytes gave "P0006 13" (fuel shutoff
  valve), which makes no sense for an MMI.
- 5F `00 1A 0B` = `0x001A0B` = **6667**. A German forum post lists 6667 on a C7 A6 as "Optischer Datenbus
  Informationselektronik 1" (optical bus, MMI). The owner confirms (2026-12-01): VCDS shows it on 5F as
  **U10CA 00** "Optical Data Bus for Information Electronics 1: Intermittent Disruption"; added to the local CSV.
- B201A as SAE value is `0xA01A` = 40986 ≠ 1555, so the letter code is not derived from the number.
- Engine codes in the owner's fault list: the 6-digit number equals the SAE code's 16-bit value for 415 of 416
  entries (P0601 ↔ 001537 = `0x0601`; one entry, P0380/000869, is a list error). So in the engine (and, by
  VAG's practice, the gearbox) VAG numbers follow SAE: `00 06 01` → 001537 → P0601.
- The earlier code example `D1 11 00 → U1111 00` was never real car data; the only UDS faults captured so far
  are the two from 5F.

**Decoding in `Dtc` since 2026-12-01:** top byte `00` → VAG number, shown as 6 digits; its SAE code (lower two
bytes) only for addresses 01 and 02 (`Dtc.SAE_ADDRESSES`). Top byte not `00` → treated as SAE J2012 format
(code + failure type), as before. Lookup keys: the 6-digit number, plus the SAE code where valid.
Known pairs that cannot be derived go into the owner's local fault CSV (owner decision): 1555 added to the B201A row; new row U10CA/006667.

**Open (verify at the car, read-only):** `19 01 FF` (reportNumberOfDTCByStatusMask) returns each module's
DTCFormatIdentifier (`00` SAE J2012-DA / ISO 15031-6, `01` ISO 14229-1 manufacturer format, `04` SAE
J2012-DA format 04). Send it to 5F and the engine (01) to confirm which format each uses.

## 17. Second car: 2012 VW Passat B7 (PQ46), EU, 2.0 TDI (2026-12-02)

### 17.1 The app failed on it (phone logs `20261202-085901.log`, `20261202-085947.log`)

VNCI, lock, TLS and IoCtls fine (battery 11.9 V, ignition 1). The UDS gateway request `22 2A 2A` on 0x710/0x77A
got no answer: three `00c9` ~300 ms apart, then `0133` (section 8.6). `listModules` stopped there.
The third attempt (09:00:10) lost the VNCI itself (IoCtl unanswered, WiFi gone 8 s later): power, not protocol.

### 17.2 ODIS captures (`captures\02_passat_b7\`: `01_connect`, `07_full_scan`, `07c_ident_all`)

ODIS needed the project **VW46X** selected by hand (the A6 is AU57X). ODIS showed 24 control units, events on
01 02 03 08 09 15 25 37 42 44 53 69 (`01_connect\notes.txt`). Frames below are `07_full_scan` unless noted.

- **Gateway J533 is on TP2.0 destination 0x1F** (F1AA "J533", F197 "J533  Gateway"); ODIS never sends anything
  to 0x710. ODIS reads the installation list as **`22 04 A1`** (req 3666, resp 3669; 01_connect 9293/9394;
  07c_ident_all 3962).
- **`22 04 A1` answer: 4-byte entries** (65 on this car): `address, TP2.0 destination, flags, byte 4`.
  - Flags `05` on exactly ODIS's 12 "event" modules plus 19 itself, `01` on 12 more, `00` on the rest:
    **bit 0 = installed, bit 2 = has fault**. 25 installed (ODIS showed 24).
  - Destinations agree with every TP2.0 module ODIS opened (02→02, 03→03, 15→05, 44→09, 25→14, 53→19, 19→1F,
    09→20, 46→21, 4F→28, 61→33, 69→43) and with all nine A6 TP2.0 destinations (36→26, 09→20, 46→21, 42→22,
    52→23, 62→24, 72→25, 16→2A, 20→16; section 8.3/11). The list also carries a destination for modules that are
    UDS on this car (01→01, 17→07, 08→2C …), so a destination does not mean the module talks TP2.0.
  - Byte 4: `00` drive train, `01` comfort, `02` infotainment, `0A`/`05` others (**verify**: probably the bus).
  - Entries with destination `00` at the end (`BE`, `BF`, `2B`, `05`, `A6`, `A5`, `8C`, `51`, `40`, `C2`) have no
    TP2.0 channel.
- **`31 B8 00 00` is not needed for the list.** ODIS sends this KWP routine (forbidden for us) to the gateway first
  (3658 → `71 B8 …`), but on a fresh 0x1F channel it read `22 04 A1` without it (channel opened 6514 with `1A 9B`,
  `22 04 A1` 6610, positive answer 6649).
- **UDS modules on CAN** (F197 / F1AA): 01 7E0/7E8 "R4 2,0L EDC" J623; 17 714/77E KOMBI J285; 08 746/7B0
  Climatronic J255; 42 74A/7B4 TUER-SG FT J386; 52 74B/7B5 TUER-SG BT J387; 55 754/7BE AFS-ECU J745; 56 76C/7D6
  RNS315-EU J794; 10 70A/774 PARKHILFE 8K J446; 16 70C/776 LENKS.MODUL J527. Response = request + 0x6A (OBD pair for
  the engine), as on the A6. Same CAN ID ↔ address as the A6 for 17, 08, 55, 10, 01.
- **TP2.0 modules** (KWP `1A 9B` part number / name): 02 DSG 02E300057A; 03 J104 ABS; 15 J234 airbag;
  44 J500 steering; 25 immobilizer; 53 J540 EPB; 09 J519 BCM PQ47; 46 KSG PQ47; 4F J520; 61 J840 battery regulation;
  69 J345 trailer; 19 J533.
- Not opened by ODIS although flagged installed: 04 (dest 13), 62 (24), 72 (25), and **37 (dest 5B, has-fault flag
  set; ODIS listed 37 with an event)**, so ODIS's event column for 37 comes from the gateway list alone.
- **SetComParams are byte-identical to our templates** apart from handle, CAN IDs and TP2.0 destination:
  TP2.0 block (3652) = `tp20_block.hex`; physical ISO-TP (3262) = `isotp_header.hex` + one entry.
- **ODIS's functional table has 16 IDs** (3306): 746 769 714 74A 74B 7E0 74F 754 773 76C 70A 76F 70C 767 76B 70B.
  Six of them (74A, 74B, 74F, 76C, 70C, 76B) are **not in the A6 table**, so a scan with the A6 table would miss the
  front doors, the radio and the steering column module. The functional request itself is still one frame to 0x700.

### 17.3 Consequences (owner decision 2026-12-02)

- The module list comes **only from the gateway**: UDS `22 2A 2A/26/28/29` on 0x710, else TP2.0 0x1F `22 04 A1`.
  No per-car or per-platform module list.
- UDS modules are found with a functional `3E 00` accepting every 11-bit diagnostic response ID (`scan --wide`
  table; 141 entries were accepted on the A6, section 10.1).
- Implemented in `ModuleList` (core), used by the CLI `modules` and the app; checked offline against the 17.2
  list: 25 installed, 13 with faults, every transport as ODIS used it; 04 and 37 have no name in the lookup.
- Address ↔ UDS CAN ID and address ↔ TP2.0 destination come, in this order, from: a UDS module that answered `3E 00`
  and is in the VW-wide lookup; the gateway's own TP2.0 destination; the VW-wide lookup's TP2.0 entry. Each lookup
  entry cites its evidence. A listed address that cannot be mapped is shown as "not supported yet".
- To check at the A6 (read-only): does its UDS gateway also answer `22 04 A1`?

### 17.4 The app on the Passat (2026-12-02 13:22–13:25, phone log `20261202-132203.log`, archive `app_logs\20261202\`)

- **Module list worked:** UDS gateway 0x710 gave status `0x0133` (no answer); TP2.0 gateway 0x1F `22 04 A1` → 25
  installed; functional `3E 00` (wide table) → 9 UDS responders, all in the lookup. Every transport as in 17.2.
- **Fault scan of all 25 in ~7 s**, no stall. 21 modules read; 04 (dest 13), 37 (dest 5B), 62 (dest 24), 72 (dest 25)
  fail at once: STARTCOMM ends with status `0x1770` (6000), no response. So the gateway lists them (37 even with
  its fault flag) but they do not answer TP2.0 on the destination it gives. ODIS never opened them either (17.2).
- **TP2.0 identification fails on this car:** the A6's TP2.0 modules answer `22 F1xx` (13); the Passat's refuse it
  (02 `7F 22 80`, others `serviceNotSupported`). ODIS identifies them with **KWP `1A 9B`, then `1A 91`, `1A 86`**
  (`07c_ident_all` timeline lines 46–51, 125–129, 462–471; dest 02, 03, 05, 19, 20, 43 …). `1A` is in the KWP
  allowlist. UDS modules' identification worked.
- **Answer layouts** (all of ODIS's answers in `07c_ident_all`, dest 02, 03, 05, 09, 14, 19, 21):
  - `5A 9B`: part number (12 chars), software version (4; on 14 and in subsystems the first char has bit 7 set,
    `B0 34 30 30` = "0400" with it masked), 10 bytes not decoded (`03 00 xx xx 00 00 00 00 14 BF` on most; coding /
    workshop data?), component text (20, e.g. `J104   C2 450M V46D`). Then optional subsystems, each `9B` + the same
    46 bytes (21: "LIN BACKUP HORN", "Neigungssensor"; 14: "ELV").
  - `5A 91`: fields `<length incl. itself><text>` up to `FF`: hardware part number (13), a 3-char field (`F10`,
    `K03`, `H03`, `008`; taken as hardware version, like UDS F1A3), a 4-char field (`0003`, `----`; unknown).
  - `5A 86`: `<length incl. itself><serial, 14 chars>`, then FAZIT-like text up to `FF`
    (` GNO-KRB14.08.11  H19   00011865`); 05 adds more `86 12 …` entries after the `FF` (not read).
- **Implemented 2026-12-02** (`Diagnostics.readKwpIdent`, not yet tried at the car): TP2.0 identification sends the
  `22` batch first (A6 path, unchanged); if the module answers negative, `1A 9B`, `1A 91`, `1A 86`; fields go under
  the UDS DID of the same meaning (F187, F189, F197, F191, F1A3, F18C, F17C), the rest under pseudo-IDs
  `0x1A9B00` (undecoded bytes), `0x1A9B01+` (subsystems), `0x1A9100`. Parsers checked offline against the capture.

## 18. Third car: 2019 Skoda Rapid (PQ26), app only (2026-12-02 13:35–13:39, phone log `20261202-133544.log`)

No ODIS capture of this car. Archive `app_logs\20261202\` (VIN in the file names; not in this repo).

- **No gateway list:** UDS gateway 0x710 answers but refuses `22 2A 2A` with `7F 22 31` (requestOutOfRange) in the
  default **and** the extended session (`10 03` → `50 03 00 32 01 F4`). TP2.0 0x1F: STARTCOMM status `0x1770`.
  Which DID (if any) holds this gateway's installation list is unknown; an ODIS capture would show it.
- **Functional `3E 00` → 10 responders:** 7E8 (01), 77D (03), 7B0 (08), 774 (10), 77F (15), 77E (17), 77A (19),
  77C (44), 7DD (5F) and **778** (request 0x70E), which is not in the lookup (address unknown; read its `F197`/`F1AA`
  to name it). The app listed the 9 known ones; faults of all 9 in ~3 s.
- 03 answers as `EBC 460 ESP`, J104, ODX `EV_Brake1ESCEBC460PQ26L` (so PQ26). Faults: 03 `00 01 CB` status `88`,
  08 `12 01 01` status `08`, 5F `00 06 65` status `08`; the others none.
- **Connection lost when the app went to the background:** 13:36:03 the owner tapped the fault's Google search
  button (Chrome opened, logcat: Faultline task `TO_BACK`); 13:36:09 the TLS socket and the lock socket both failed
  with `SocketException: Software caused connection abort` (ECONNABORTED); the VNCI WiFi itself stayed up until
  13:37:04. ECONNABORTED is what Android gives when it destroys the sockets of an app that lost network access
  (background restriction) — likely cause, not proven (no ConnectivityService line in logcat). The app then kept
  polling the dead session every 5 s ("VNCI not responding") without reconnecting. Same risk on any car.
- **Fix written 2026-12-02 (not yet tried at the car):** a foreground service of type `connectedDevice`
  (`data/ConnectionService.kt`, notification "Connected to the VNCI") runs from connect to disconnect, so Android keeps
  the app's network while another app is in front. If a status poll fails anyway, the app reconnects (3 tries: first on
  the WiFi network still held, then joining it again), keeping the module list, faults and the session log; if all fail,
  the modules screen shows "Reconnect".

