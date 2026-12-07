# VNCI 6154A protocol (as used by ODIS-E)

How a client talks to a VNCI 6154A over its WiFi hotspot, reconstructed from decrypted ODIS-E
captures. Evidence (frame numbers) is in [FINDINGS.md](FINDINGS.md); full message dumps are in
the research archive (`captures/<name>/messages.jsonl`, produced by `tools/decode.py --jsonl`).

**Status:** layouts below are read from captures of one unit (VNCI 6154A, image
`34.0r00-16207-3691`, D-PDU-API 34.0.0) talking to one car (Audi A6 C7.5). Anything marked
**(verify)** is inferred and must be confirmed when our own client first talks to the VNCI.
Field names follow ISO 22900-2 (D-PDU API), whose calls this protocol mirrors.

All integers are **big-endian**. Offsets are byte offsets **within the message**, where offset 0
is the command byte (i.e. after the length prefix).

---

## 1. Overview

```
1. Discovery        UDP multicast 6154            (optional; IP is fixed at 192.168.61.54)
2. Lock             TCP 6154, clear text          LOCK REQUEST, SET TIME, REQUEST MODULES
3. Diagnostic chan. TCP 4500, TLS 1.3             greeting, IoCtl, links, primitives
4. Keep-alive       TCP 6154 LOCK SIGN every 5 s  for as long as the session lasts
5. Close            links closed, TLS closed, LOCK RELEASE
```

The VNCI is **single-client**: while one client holds the lock, the discovery reply advertises
its IP and session ID. The VNCI does the CAN transport itself (ISO 15765 ISO-TP and VW TP2.0,
including flow control and TP2.0 channel setup). The client sends complete UDS/KWP requests and
receives complete responses.

## 2. Network

| Item | Value |
|---|---|
| SSID | `VAS6154-<serial>` |
| Security | WPA2-PSK (CCMP), 2.4 GHz; factory password `12345678` |
| VNCI IP | `192.168.61.54/24`; also the DHCP and DNS server. **No default gateway is handed out.** IP unchanged after a power cycle. |
| HTTP | `GET http://<vnci>/ioctl/GetWlanSettings`, no authentication, returns WiFi settings incl. the password in clear. Do **not** call `Set…` endpoints. |

## 3. Discovery (UDP 6154, clear text, optional)

- Request: client → **`239.255.1.1:6154`** (also IPv6 `ff14::c692:31ac`), 51 bytes:
  4-byte length (`0x2b`), then `"VAS6154\0"` `"000\0"` `"<client ip>\0"`, zero padding, last 4 bytes =
  local wall-clock time as Unix seconds (see 4.2). ODIS repeats it every 0.5 s while searching, then every 5 s.
- Reply: VNCI → **`239.255.1.2:6154`** (multicast, so the client must **join group 239.255.1.2**),
  167 bytes: length `0x9f`, then NUL-separated ASCII: `"VAS6154A100"`, `"192.168.61.54/24"`, …,
  status (`"0011"` free / `"1011"` locked), serial (`"<serial>"`), `"00"`, `"00"`; when locked also the
  owner's IP and session ID. Exact field list **(verify)**.

## 4. Lock channel (TCP 6154, clear text)

### 4.1 Frame

Every message, both directions, is exactly **175 bytes**:

| Offset (from start of frame) | Size | Field |
|---|---|---|
| 0 | 4 | length = `0x000000AF` (**includes** the length field itself) |
| 4 | 4 | command; reply = `command | 0x80000000` |
| 8 | 4 | parameter |
| 12 | 163 | body, zero-padded ASCII (or binary for SET TIME) |

### 4.2 Commands (in ODIS order)

| Cmd | Param | Request body | Reply body |
|---|---|---|---|
| 0 LOCK REQUEST | `15000` (`0x3A98`; lock timeout in ms?) **(verify)** | `LOCK REQUEST;SID=<8 hex>` | `response: lock accepted`, `2` |
| 5 SET TIME | 0 | 4 zero bytes, then 4-byte time = **local** wall-clock time encoded as if UTC, in Unix seconds | empty |
| 3 REQUEST MODULES | 0 | `REQUEST MODULES;SID=<sid>` | `image=34.0r00-16207-3691&D-PDU-API=34.0.0` |
| 2 LOCK SIGN | 0 | `LOCK SIGN;SID=<sid>`, **every 5 s** | `response: alive` |
| 1 LOCK RELEASE | 0 | `LOCK RELEASE;SID=<sid>` | `response: release` |

The SID is chosen by the client (8 uppercase hex digits). The diagnostic channel (TLS) is opened
right after REQUEST MODULES. The driver config says the VNCI drops a client after 3 missed signs
**(verify)**.

## 5. Diagnostic channel (TCP 4500, TLS)

### 5.1 TLS

- TLS **1.3**, `TLS_AES_256_GCM_SHA384`, SNI **`server`**, **no client certificate**.
- Server certificate: the public mbedTLS test certificate (`CN=localhost, O=PolarSSL`, issuer
  `PolarSSL Test CA`), valid until **2029-02-10**. Clients must not check dates or hostname; pin
  the certificate by SHA-256 fingerprint (trust on first use per VNCI serial). Other firmware may
  present a different certificate.
- Python `ssl` with `CERT_NONE` and SNI `server` completes the handshake (`tools/vnci_probe.py`).

### 5.2 Framing

Each message: **4-byte length (of what follows, excluding itself)**, then the message, whose first
byte is the **command**. A reply uses `command | 0x80`. Several messages can share a TLS record and
one message can span records: buffer per direction and split on the length.

A **zero-length message** (length `0`) exists: the VNCI sent one once before it stopped answering;
ODIS then sent one every 5 s and the VNCI echoed it (keep-alive / liveness check?) **(verify)**.

### 5.3 Commands

| Cmd → VNCI | Reply / event ← VNCI | Meaning (ISO 22900-2) |
|---|---|---|
| — | `0E` | Greeting, sent unprompted right after the TLS handshake |
| `06` | `86` | PDUIoCtl (no link) |
| `10` | `90` | Create ComLogicalLink |
| `12` | `92` | Set ComParams for a link (also carries the CAN ID / TP2.0 address) |
| `02` | `04` status events, `03` results | PDUStartComPrimitive |
| `05` | — | Temporary ComParam update for the next primitive (ODIS uses it on functional links; not needed by us) |
| `13` | `93` | Disconnect link |
| `11` | `91` | Destroy link |

### 5.4 `0E` greeting (VNCI → client)

56 bytes, TLV-like; contains dates (e.g. `07 EA 0B …` = 2026-11, `07 E4 05 18` = 2020-05-24) and the
ASCII IDs `IR14690C` and `IR12548J`. Content is not needed: **wait for it** before sending commands
**(verify that waiting is required)**.

### 5.5 `06` IoCtl / `86` reply

Request, 12 bytes: `06`, `FF FF` (no link), IoCtl ID (1 byte), 8 bytes parameter (zero except `83`).
Reply, 16+ bytes: `86`, `FF FF`, ID, 4 bytes status (0), **4-byte value at offset 8**, 4-byte value
size at offset 12 (`4`).

| ID | Name | Seen value |
|---|---|---|
| `05` | READ_VBATT | battery in mV (`0x2E68` = 11 880 mV) |
| `10` | READ_IGNITION_SENSE_STATE | 1 = ignition on, 0 = off |
| `13` | GET_WLAN_STATUS | 20-byte reply: value `0x64` at 8, signed RSSI in dBm at 16 (`FF FF FF CE` = −50) |
| `83` | (unknown) | sent once at start with the client time at offset 4 and `00 05 58 5A`; reply value grows (VCI clock?) **(verify)** |
| `85`, `86` | (unknown) | sent once at start; reply 0 |

ODIS polls `05`, `10`, `13` every ~3 s while connected.

### 5.6 Links

**`10` Create link** (14 bytes): `10 FF FF 06 0E 00 00 00 00 00 00 00 00 <type>`.

| `<type>` | Used for | Handles assigned by the VNCI |
|---|---|---|
| `02` | UDS on CAN (ISO-TP), physical and functional | `0x0000`, `0x0001`, … |
| `64` | VW TP2.0 | `0x00C8` (200), `0x00C9`, … |
| `11` | OBD on CAN (ODIS's emissions clear) | `0x0142` seen |

Reply `90` (11 bytes): `90 <handle 2> FF FF FF FF 00 00 00 00`. The handle is used in bytes 1–2 of
every later message about this link. Handles are reused after `11` Destroy.

**`12` Set ComParams.** Header, common to all variants:

| Offset | Size | Field | UDS / ISO-TP | TP2.0 |
|---|---|---|---|---|
| 0 | 1 | `12` | | |
| 1 | 2 | link handle | | |
| 3 | 4 | protocol | `0x000000A3` | `0x00000065` |
| 7 | 4 | number of ComParams? | `0x31` | `0x48` |
| 11 | 4 | ? | `0x44` | `0x44` |
| 15 | 4 | ? | `0x16` | `0x16` |
| 19 | 4 | number of CAN ID table entries | 1 (physical), more (functional) | 1 |

Then a fixed block of timing/bus ComParams. Values recognisable in it: CAN bit rate `0x0007A120`
(500 000) at offset 236 (ISO-TP), a second bit rate `0x0003D090` (250 000), fill byte `0x55`, timeouts
such as `0x07D0` (2000), `0x0FA0` (4000), `0x2710` (10 000), `0x0927C0` (600 000), and tester-present
settings with the message `3E 80` at offsets 81–82 (enable flag nearby). The VNCI probably sends
tester present itself **(verify)**.

**ISO-TP physical link (325 bytes).** Across all 89 physical links in the captures, the block is
**byte-identical except**: the link handle (1–2), the request CAN ID, the response CAN ID, and in 2
cases a timeout at 65–68 (`0x000F4240` = 1 000 000 normally, `0x004C4B40` = 5 000 000).
So a client can **use ODIS's block as a template and patch only the handle and the two IDs.**

CAN ID table entry (22 bytes; the first one starts at offset 303):

| Entry offset | Size | Field |
|---|---|---|
| 0 | 4 | entry index (0, 1, …) |
| 4 | 2 | ID type: `0x0005` = 11-bit CAN, `0x0007` = 29-bit CAN |
| 6 | 4 | request CAN ID (e.g. `0x714`) |
| 10 | 2 | ID type |
| 12 | 4 | response CAN ID (e.g. `0x77E`) |
| 16 | 2 | `00 00` |
| 18 | 4 | `FF FF FF FF` |

So for the first entry: request ID at **309–312**, response ID at **315–318**. Functional links
append more entries (545, 457, 1711 bytes) and have `02` instead of `01` at offset 186 **(verify
meaning)**. 29-bit entries seen: request `0x17FC00xx`, response `0x17FE00xx` (VW's extended
addressing, xx = module): relevant for other cars. ID type `<ext>0D` (e.g. `6B0D`) = 11-bit
**extended addressing** with address byte `<ext>` (ODIS log: `728.6B 11-Bit Extended Addressing`).

**Functional requests go out as one CAN frame to 0x700** (ODIS log `funcRequAddress=…{700 …}`;
`00 00 07 00` at offset 220 of the header). The ID table of a functional link only lists which
responses to accept, so it can be widened without transmitting on more IDs (FINDINGS 10.1).

**TP2.0 link (286 bytes).** Across all 38 TP2.0 links, the block is byte-identical except the link
handle and the **TP2.0 destination byte at offsets 128 and 285** (e.g. `0x26` = driver seat). The VNCI
opens the TP2.0 channel itself (request `0x200`, replies on `0x300`–`0x303`). Same template approach.

Reply `92`: `92 <handle> 00 …` (status 0 = OK).

**Close:** `13 <handle>` → `93 <handle> 00…`, then `11 <handle>` → `91 <handle> 00…`.

### 5.7 `02` Start primitive

| Offset | Size | Field |
|---|---|---|
| 0 | 1 | `02` |
| 1 | 2 | link handle |
| 3 | 4 | **hCoP**: primitive handle chosen by the client, incrementing; echoed in `03`/`04` |
| 7 | 4 | Time (0) |
| 11 | 4 | NumSendCycles (1; 0 for STARTCOMM/STOPCOMM) |
| 15 | 4 | NumReceiveCycles (1; 0 for STARTCOMM/STOPCOMM) |
| 19 | 1 | TempParamUpdate? `1` on the first requests after link setup, else `0` **(verify)** |
| 20 | 1 | CopType: `01` STARTCOMM, `02` STOPCOMM, `04` SENDRECV |
| 21 | 4 | request length *n* |
| 25 | 1 | 0 |
| 26 | 4 | number of expected-response entries *k* |
| 30 | *n* | **request bytes** (UDS or KWP) |
| 30+*n* | … | *k* expected-response entries |

Expected-response entry:

| Size | Field |
|---|---|
| 1 | ResponseType: `00` positive, `01` negative |
| 4 | AcceptanceId (reported back in `03` offset 11) |
| 4 | number of mask/pattern bytes *m* |
| 4 | number of unique response IDs (0 = any) |
| 2*m* | mask and pattern bytes **interleaved**: mask₀ pattern₀ mask₁ pattern₁ … |

ODIS's entries:
- **UDS:** 3 entries: positive `[FF,SID+0x40]` (accept 0); negative `[FF,7F][FF,SID]` (accept 1);
  the same negative again (accept 2).
- **TP2.0:** 2 entries with *m* = 0 (match anything): negative/accept 0, positive/accept 1.

Sequence per link: `STARTCOMM` (no data) → any number of `SENDRECV` → `STOPCOMM`. On TP2.0 links
`STOPCOMM` carries KWP `82` (StopCommunication), answered `C2`.

### 5.8 `04` status event (VNCI → client)

13 bytes: `04`, link (2), hCoP (4), 4-byte timestamp (or `FF FF FF FF` for the final event), 2-byte code.

| Code | Meaning |
|---|---|
| `00 C9` | executing (repeats ~300 ms apart while the VNCI retries a non-answering module) |
| `00 00` with `FF FF FF FF` | primitive finished |
| `01 33` | no response from the module (after the retries) |
| `17 70` | TP2.0 channel closed / could not be opened (e.g. module not installed) |
| `17 E1` | TP2.0 channel error |

### 5.9 `03` result (VNCI → client)

| Offset | Size | Field |
|---|---|---|
| 0 | 1 | `03` |
| 1 | 2 | link handle |
| 3 | 4 | hCoP |
| 7 | 4 | 0 |
| 11 | 4 | AcceptanceId of the matched expected response (0 positive, 1 negative for UDS) |
| 15 | 4 | timestamp |
| 19 | 4 | timestamp (non-zero for multi-frame responses) |
| 23 | 2 | `00 04` (ID size?) |
| 25 | 4 | **response CAN ID** (`0x77E`, or `0x300`–`0x303` for TP2.0) |
| 29 | 2 | 0 |
| 31 | 4 | response length *n* |
| 35 | *n* | **response bytes** |

A `7F xx 78` (response pending) is handled by the VNCI within the primitive: ODIS never saw one as a
result **(verify)**. A primitive normally produces: `04 00C9`, `03` result, `04 finished`.

## 6. Session recipe (what ODIS does; what our client copies)

1. TCP 6154: LOCK REQUEST → SET TIME → REQUEST MODULES. Start LOCK SIGN every 5 s.
2. TCP 4500: TLS handshake → receive `0E` greeting.
3. IoCtl `83`, `85`, `86`, then `10`, `05` (poll `05`/`10`/`13` every ~3 s while idle). **(verify which are required)**
4. Per module: `10` create link → `12` ComParams (template + IDs) → `02` STARTCOMM → `02` SENDRECV… → `02` STOPCOMM → `13` → `11`.
5. Close TLS → LOCK RELEASE.

## 7. Diagnostic services we use

Our client may only send what CLAUDE.md allows. Never `2E` (ODIS writes `2E F1 98` / `2E F1 99` to
every UDS module it opens), `31`, OBD `04`, etc.

### UDS modules (ISO-TP links)

| Purpose | Request | Response |
|---|---|---|
| Extended session | `10 03` | `50 03 00 32 01 F4` (P2 = 50 ms, P2* = 5 000 ms) |
| Default session (leaving) | `10 01` | `50 01 …` |
| Tester present | `3E 00` | `7E 00` |
| Identification | `22 <DID>` one per request: `F187 F189 F191 F1A3 F19E F1A2 F1A0 F1A1 F1AA F1DF F197 F17C F18C F1AB F1A4 F1E0 0600 F1A5 F17B 0606` | `62 <DID> <data>` |
| Read DTCs | `19 02 04`, `19 02 08` (status masks) | `59 02 <availability> {DTC 3 B, status 1 B}…` |
| DTC extended data | `19 06 <DTC 3 B> FF` | `59 06 …` |
| Clear DTCs | `14 FF FF FF` | `54` |

### TP2.0 modules (KWP2000 / UDS mix)

| Purpose | Request | Response |
|---|---|---|
| Identification | `22` with several DIDs in one request, e.g. `22 F1 87 F1 89 F1 91 F1 A3 F1 A5 F1 DF` | one `62` with all of them |
| ECU identification (KWP) | `1A 9B`, `1A 9D` | on this car always `7F 1A 11` (not supported); ident comes from `22` |
| Read DTCs | `18 02 FF 00` | `58 <count> {DTC 2 B, status 1 B}…` |
| Freeze frame | `12 00 04 <DTC 2 B>` | `52 …` |
| Clear DTCs | `14 FF 00` | `54 FF 00` |
| End | `82` (on STOPCOMM) | `C2` |

### Gateway J533 (UDS, 0x710/0x77A)

| Request | Meaning |
|---|---|
| `22 2A 2A` | list of diagnostic addresses (one byte each, zero-padded; some repeat) |
| `22 2A 26` (same as `22 04 A3`) | bitmask, one bit per list entry, MSB first: **installed** |
| `22 2A 28` | same layout: **has a stored fault** |
| `22 2A 29` | one byte per entry, values 0–3: probably the **bus segment** the module sits on (all 9 TP2.0 modules are on segment 2, but so are 4 UDS modules, so it does **not** tell the protocol) **(verify)** |
| `22 2A 2B` | NRC 31 on this car |

The gateway gives **addresses**, not CAN IDs or TP2.0 destinations. Mapping address → transport
(ISO-TP IDs or TP2.0 destination) needs a table; see FINDINGS 8.2/8.3 for this car's 37 modules.
