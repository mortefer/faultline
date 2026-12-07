"""Build the app's demo-mode data file from a decoded capture (no car needed afterwards).

Reads `messages.jsonl` (from `tools/decode.py --jsonl`) of an ODIS capture that read the
identification of every module (Phase 1: `01_phase1_all`), keeps the last value of each
identification DID per module, adds the module list and the faults seen at the car, and
writes a JSON file for `MockVehicleRepository`.

Personal data is replaced before anything is written, because the output goes into the repo:
VIN (F190), ECU serial numbers (F18C), FAZIT IDs (F17C) and the VNCI serial.

Usage:
  .venv/bin/python tools/make_demo_fixture.py ../vnci-android/captures/01_phase1_all/messages.jsonl \
      app/src/main/assets/demo/a6_c7.json
"""

import argparse
import json
from pathlib import Path

# Diagnostic address per UDS response CAN ID and per TP2.0 destination: the A6 as confirmed at
# the car (FINDINGS 10, 11). Names come from :core's AddressBook in the app, not from here.
UDS_ADDRESS = {
    0x7E8: 0x01, 0x7E9: 0x02, 0x77D: 0x03, 0x7B0: 0x08, 0x774: 0x10, 0x7C1: 0x13,
    0x77F: 0x15, 0x77E: 0x17, 0x77A: 0x19, 0x784: 0x28, 0x7BF: 0x34, 0x78B: 0x3B,
    0x7B8: 0x3C, 0x77C: 0x44, 0x7D9: 0x47, 0x7BC: 0x53, 0x7BE: 0x55, 0x7DD: 0x5F,
    0x7B1: 0x69, 0x7D3: 0x6C, 0x78D: 0x6D, 0x790: 0x85, 0x7C0: 0x8B, 0x7C2: 0x8E,
    0x7C8: 0x8F, 0x7C9: 0x90, 0x794: 0xAC,
}  # fmt: skip
TP20_ADDRESS = {0x20: 0x09, 0x2A: 0x16, 0x16: 0x20, 0x26: 0x36, 0x22: 0x42, 0x21: 0x46,
                0x23: 0x52, 0x24: 0x62, 0x25: 0x72}  # fmt: skip

# Gateway: installed but not reached yet (FINDINGS 11), and not listed but answering (47).
UNREACHED = [0x04, 0x05]
NOT_IN_GATEWAY_LIST = [0x47]

# Faults read by :cli on 2026-11-30 (FINDINGS 11).
DTCS = {
    0x5F: [{"protocol": "UDS", "code": "000613", "status": 0x09},
           {"protocol": "UDS", "code": "001A0B", "status": 0x08}],
    0x36: [{"protocol": "KWP_TP20", "code": "082F", "status": 0x60},
           {"protocol": "KWP_TP20", "code": "0D04", "status": 0x65}],
}  # fmt: skip

# Identification DIDs kept (what ODIS and :cli read); everything else is dropped.
KEEP_DIDS = {
    0xF187, 0xF189, 0xF191, 0xF1A3, 0xF19E, 0xF1A2, 0xF1A0, 0xF1A1, 0xF1AA, 0xF1DF, 0xF197,
    0xF17C, 0xF18C, 0xF1AB, 0xF1A4, 0xF1E0, 0x0600, 0xF1A5, 0xF17B, 0x0606,
}  # fmt: skip
REDACT = {0xF18C: "<serial>", 0xF17C: "<fazit>", 0xF190: "<vin>"}


def u(b: bytes, off: int, n: int) -> int:
    return int.from_bytes(b[off : off + n], "big")


def collect(messages: Path) -> dict[int, dict[int, str]]:
    """Last raw value (hex) of each kept DID, per diagnostic address."""
    tp20_dest: dict[
        tuple[int, int], int
    ] = {}  # (stream, link handle) -> TP2.0 destination
    values: dict[int, dict[int, str]] = {}
    for line in messages.open(encoding="utf-8"):
        rec = json.loads(line)
        if rec.get("channel") != "vci" or not rec.get("hex"):
            continue
        msg = bytes.fromhex(rec["hex"])
        key = (rec["stream"], u(msg, 1, 2))
        if msg[0] == 0x12 and rec["dir"] == "to_vci":
            if len(msg) == 286 and msg[6] == 0x65:
                tp20_dest[key] = msg[128]
            else:
                tp20_dest.pop(key, None)
            continue
        if msg[0] != 0x03 or rec["dir"] != "from_vci" or len(msg) < 35:
            continue
        data = msg[35 : 35 + u(msg, 31, 4)]
        if len(data) < 4 or data[0] != 0x62:
            continue
        can = u(msg, 25, 4)
        address = (
            TP20_ADDRESS.get(tp20_dest[key])
            if key in tp20_dest
            else UDS_ADDRESS.get(can)
        )
        if address is None:
            continue
        for did, value in split_dids(data[1:]):
            if did in KEEP_DIDS:
                values.setdefault(address, {})[did] = value.hex()
    return values


# Lengths of the DIDs ODIS reads in one batched request on TP2.0 modules
# (`22 F187 F189 F191 F1A3 F1A5 F1DF`, FINDINGS 8.3); same lengths as on UDS modules.
BATCH_LENGTHS = {0xF187: 11, 0xF189: 4, 0xF191: 11, 0xF1A3: 3, 0xF1A5: 6, 0xF1DF: 1}


def split_dids(body: bytes) -> list[tuple[int, bytes]]:
    """`<did><data>[<did><data>…]` → pairs. Only batches of known-length DIDs are split."""
    out = []
    while len(body) >= 3:
        did = u(body, 0, 2)
        n = BATCH_LENGTHS.get(did)
        rest = body[2:]
        if (
            n is None
            or len(rest) == n
            or len(rest) < n + 2
            or u(rest, n, 2) not in BATCH_LENGTHS
        ):
            out.append((did, rest))
            break
        out.append((did, rest[:n]))
        body = rest[n:]
    return out


def main() -> None:
    ap = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    ap.add_argument("messages", type=Path)
    ap.add_argument("out", type=Path)
    args = ap.parse_args()

    values = collect(args.messages)
    addresses = sorted(
        set(UDS_ADDRESS.values()) | set(TP20_ADDRESS.values()) | set(UNREACHED)
    )
    modules = []
    for address in addresses:
        ident = values.get(address, {})
        modules.append(
            {
                "address": f"{address:02X}",
                "reachable": address not in UNREACHED,
                "inGatewayList": address not in NOT_IN_GATEWAY_LIST,
                "gatewayFault": address in DTCS,
                "ident": [
                    {
                        "did": f"{did:04X}",
                        "hex": REDACT[did].encode().hex() if did in REDACT else raw,
                    }
                    for did, raw in sorted(
                        ident.items(), key=lambda kv: sorted(KEEP_DIDS).index(kv[0])
                    )
                ],
                "dtcs": DTCS.get(address, []),
            }
        )
    fixture = {
        "source": "Audi A6 C7.5 2015 (MLB), ODIS capture 2026-11-30 + faultline cli; VIN/serials/FAZIT redacted",
        "vci": {
            "ssid": "VAS6154-<serial>",
            "batteryMillivolts": 12410,
            "ignitionOn": True,
            "rssi": -34,
        },
        "modules": modules,
    }
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(fixture, indent=1) + "\n", encoding="utf-8")
    with_ident = sum(1 for m in modules if m["ident"])
    print(f"wrote {args.out}: {len(modules)} modules, {with_ident} with identification")


if __name__ == "__main__":
    main()
