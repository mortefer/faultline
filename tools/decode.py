"""Decode a VNCI capture into a readable timeline: markers, lock channel, VCI messages, UDS.

Needs tshark and, for the TLS channel (TCP 4500), the TLS key log written during the capture
(`all_tls_keys.log`, see tools/tls_capture.ps1). Protocol facts: docs/FINDINGS.md sections 6-7.

Usage (on the Mac: .venv/bin/python tools/decode.py ...; tshark is taken from PATH):
  .venv\\Scripts\\python.exe tools\\decode.py captures\\00b_tls            # UDS view
  .venv\\Scripts\\python.exe tools\\decode.py captures\\00b_tls --all      # every message
  .venv\\Scripts\\python.exe tools\\decode.py X.pcapng --keylog keys.log --out timeline.txt
"""

import argparse
import json
import shutil
import subprocess
import sys
from dataclasses import dataclass, field
from pathlib import Path

TSHARK = shutil.which("tshark") or r"C:\Program Files\Wireshark\tshark.exe"
VCI_PORT = 4500
LOCK_PORT = 6154
MARK_PORT = 9
DISPLAY_FILTER = (
    # Loopback TCP 6154 is the local VAS6154App talking to ODIS (another protocol): excluded.
    f"(tcp.port=={VCI_PORT} && data)"
    f" || (tcp.port=={LOCK_PORT} && tcp.len>0 && !ipv6.addr==::1 && !ip.addr==127.0.0.1)"
    f" || (udp.dstport=={MARK_PORT} && !icmp)"
)

# --------------------------------------------------------------------------- UDS names

UDS_SERVICES = {
    0x10: "DiagnosticSessionControl",
    0x11: "ECUReset",
    0x14: "ClearDiagnosticInformation",
    0x19: "ReadDTCInformation",
    0x22: "ReadDataByIdentifier",
    0x23: "ReadMemoryByAddress",
    0x27: "SecurityAccess",
    0x28: "CommunicationControl",
    0x2E: "WriteDataByIdentifier",
    0x2F: "InputOutputControl",
    0x31: "RoutineControl",
    0x34: "RequestDownload",
    0x36: "TransferData",
    0x37: "RequestTransferExit",
    0x3D: "WriteMemoryByAddress",
    0x3E: "TesterPresent",
    0x85: "ControlDTCSetting",
}
# KWP2000 services used on TP2.0 links (FINDINGS 8.3), plus OBD mode 04. Same service byte
# can mean something else in UDS, so names are chosen by the link's protocol.
KWP_SERVICES = UDS_SERVICES | {
    0x12: "KWP ReadFreezeFrameData",
    0x14: "KWP ClearDiagnosticInformation",
    0x18: "KWP ReadDTCByStatus",
    0x1A: "KWP ReadEcuIdentification",
    0x21: "KWP ReadDataByLocalIdentifier",
    0x31: "KWP StartRoutineByLocalIdentifier",
    0x82: "KWP StopCommunication",
}
UDS_SERVICES_ON_CAN = UDS_SERVICES | {0x04: "OBD ClearEmissionDTCs (mode 04)"}
# Services that only read, or are explicitly allowed by the project rules (0x14).
# 0x82 only ends the KWP session. Everything else is flagged "NOT READ-ONLY".
READ_ONLY_SERVICES = {0x10, 0x14, 0x19, 0x22, 0x3E}
READ_ONLY_KWP = READ_ONLY_SERVICES | {0x12, 0x18, 0x1A, 0x21, 0x82}

PROTO_ISOTP = 0xA3  # SetComParams byte 6: UDS on CAN (ISO-TP)
PROTO_TP20 = 0x65  # SetComParams byte 6: VW TP2.0 (KWP2000 / UDS mix)
TP20_DEST_OFFSET = (
    128  # TP2.0 destination byte in the 286-byte SetComParams (also at 285)
)

DIDS = {
    0xF17B: "date of last coding?",
    0xF17C: "FAZIT ID",
    0xF187: "VW spare part number",
    0xF189: "VW application SW version",
    0xF18C: "ECU serial number",
    0xF190: "VIN",
    0xF191: "VW ECU HW number",
    0xF197: "system name",
    0xF198: "repair shop code / tester ID",
    0xF199: "programming date",
    0xF19E: "ASAM ODX file ID",
    0xF1A2: "ASAM ODX file version",
    0xF1A3: "VW ECU HW version",
}

NRC = {
    0x10: "generalReject",
    0x11: "serviceNotSupported",
    0x12: "subFunctionNotSupported",
    0x13: "incorrectMessageLength",
    0x14: "responseTooLong",
    0x22: "conditionsNotCorrect",
    0x24: "requestSequenceError",
    0x31: "requestOutOfRange",
    0x33: "securityAccessDenied",
    0x35: "invalidKey",
    0x72: "generalProgrammingFailure",
    0x78: "responsePending",
    0x7E: "subFunctionNotSupportedInActiveSession",
    0x7F: "serviceNotSupportedInActiveSession",
}

# --------------------------------------------------------------------------- VCI names

VCI_COMMANDS = {
    0x02: "StartComPrimitive",
    0x03: "Result",
    0x04: "Status",
    0x05: "UpdateComParam",
    0x06: "IoCtl",
    0x0E: "VciInfo",
    0x10: "CreateLink",
    0x11: "DestroyLink",
    0x12: "SetComParams",
    0x13: "DisconnectLink",
}
COP_TYPES = {0x01: "STARTCOMM", 0x02: "STOPCOMM", 0x03: "UPDATEPARAM", 0x04: "SENDRECV"}
IOCTLS = {
    0x05: "READ_VBATT",
    0x10: "READ_IGNITION_SENSE_STATE",
    0x13: "GET_WLAN_STATUS",
}
LOCK_COMMANDS = {
    0: "LOCK REQUEST",
    1: "LOCK RELEASE",
    2: "LOCK SIGN",
    3: "REQUEST MODULES",
    5: "SET TIME",
}


def u32(b: bytes, off: int) -> int:
    return int.from_bytes(b[off : off + 4], "big")


def printable(b: bytes) -> str:
    s = b.rstrip(b"\0")
    if len(s) >= 2 and all(0x20 <= c < 0x7F for c in s):
        return f'  "{s.decode()}"'
    return ""


def describe_uds(data: bytes, response: bool, kwp: bool = False) -> str:
    """One-line description of a UDS/KWP request or response.

    `response` comes from the message direction, not from the service byte: KWP's
    StopCommunication request is 0x82, which a ">= 0x50 means response" guess gets wrong.
    """
    if not data:
        return ""
    services = KWP_SERVICES if kwp else UDS_SERVICES_ON_CAN
    sid = data[0]
    if sid == 0x7F and len(data) >= 3:
        name = services.get(data[1], f"0x{data[1]:02x}")
        return f"NEGATIVE {name}: {NRC.get(data[2], f'0x{data[2]:02x}')}"
    req_sid = sid - 0x40 if response else sid
    name = services.get(req_sid, f"service 0x{req_sid:02x}")
    text = f"{name} +" if response else name
    if req_sid in (0x22, 0x2E) and len(data) >= 3:
        did = int.from_bytes(data[1:3], "big")
        text += f" {did:04X}"
        if did in DIDS:
            text += f" ({DIDS[did]})"
        text += printable(data[3:])
    return text


# --------------------------------------------------------------------------- VCI decoding


@dataclass
class Link:
    pairs: list[tuple[int, int]] = field(default_factory=list)
    proto: int = 0
    tp20_dest: int = -1

    @property
    def kwp(self) -> bool:
        return self.proto == PROTO_TP20

    def label(self) -> str:
        if self.kwp:
            return f"TP2.0 dest {self.tp20_dest:02X}"
        if not self.pairs:
            return "?"
        if len(self.pairs) == 1:
            return f"{self.pairs[0][0]:03X}/{self.pairs[0][1]:03X}"
        return f"functional, {len(self.pairs)} IDs"


def id_pairs(msg: bytes) -> list[tuple[int, int]]:
    """CAN (request, response) ID pairs in a SetComParams message: `00 05 <id> 00 05 <id>`."""
    pairs = []
    i = 0
    while True:
        i = msg.find(b"\x00\x05", i)
        if i < 0 or i + 12 > len(msg):
            return pairs
        if msg[i + 6 : i + 8] == b"\x00\x05":
            req, resp = u32(msg, i + 2), u32(msg, i + 8)
            if 0 < req <= 0x1FFFFFFF and 0 < resp <= 0x1FFFFFFF:
                pairs.append((req, resp))
                i += 12
                continue
        i += 1


class VciDecoder:
    def __init__(self) -> None:
        self.links: dict[int, Link] = {}

    def decode(self, msg: bytes, to_vci: bool) -> tuple[str, bool, bool]:
        """Return (text, is_uds, is_write)."""
        cmd = msg[0]
        base = cmd & 0x7F
        name = VCI_COMMANDS.get(base, f"cmd 0x{base:02x}")
        reply = " reply" if cmd & 0x80 else ""
        link = int.from_bytes(msg[1:3], "big") if len(msg) >= 3 else -1

        if base == 0x02 and to_vci and len(msg) >= 30:
            cop = COP_TYPES.get(msg[20], f"type 0x{msg[20]:02x}")
            hcop = u32(msg, 3)
            n = u32(msg, 21)
            uds = msg[30 : 30 + n]
            lnk = self.links.get(link, Link())
            lbl = lnk.label()
            if not uds:
                return f"{cop:<9} link {link} [{lbl}] cop {hcop:x}", False, False
            allowed = READ_ONLY_KWP if lnk.kwp else READ_ONLY_SERVICES
            write = uds[0] not in allowed
            flag = "   !! NOT READ-ONLY" if write else ""
            via = (
                "" if cop == "SENDRECV" else f" ({cop})"
            )  # e.g. KWP 82 rides on STOPCOMM
            desc = describe_uds(uds, response=False, kwp=lnk.kwp)
            return (
                f"UDS ->   [{lbl}] cop {hcop:x}  {uds.hex(' ')}   {desc}{via}{flag}",
                True,
                write,
            )
        if base == 0x03 and not to_vci and len(msg) >= 35:
            hcop = u32(msg, 3)
            can = u32(msg, 25)
            n = u32(msg, 31)
            uds = msg[35 : 35 + n]
            kwp = self.links.get(link, Link()).kwp
            desc = describe_uds(uds, response=True, kwp=kwp)
            return (
                f"UDS <-   [{can:03X}] cop {hcop:x}  {uds.hex(' ')}   {desc}",
                True,
                False,
            )
        if base == 0x04 and len(msg) >= 13:
            state = (
                "finished"
                if msg[7:11] == b"\xff\xff\xff\xff"
                else f"event {msg[11:13].hex()}"
            )
            return f"Status   link {link} cop {u32(msg, 3):x} {state}", False, False
        if base == 0x06 and len(msg) >= 4:
            io = IOCTLS.get(msg[3], f"0x{msg[3]:02x}")
            value = f" value=0x{u32(msg, 8):x}" if cmd & 0x80 and len(msg) >= 12 else ""
            return f"IoCtl{reply} {io}{value}", False, False
        if base == 0x12 and to_vci:
            proto = msg[6] if len(msg) > 6 else 0
            if proto == PROTO_TP20 and len(msg) > TP20_DEST_OFFSET:
                self.links[link] = Link([], proto, msg[TP20_DEST_OFFSET])
            else:
                self.links[link] = Link(id_pairs(msg), proto)
            return (
                f"SetComParams link {link} [{self.links[link].label()}] ({len(msg)} bytes)",
                False,
                False,
            )
        if base == 0x11 and to_vci:
            self.links.pop(link, None)
        where = (
            f" link {link}"
            if base in (0x02, 0x03, 0x04, 0x05, 0x10, 0x11, 0x12, 0x13)
            else ""
        )
        return (
            f"{name}{reply}{where}  {msg[:24].hex(' ')}{' ...' if len(msg) > 24 else ''}",
            False,
            False,
        )


def decode_lock(msg: bytes) -> str:
    cmd = u32(msg, 0)
    reply = cmd & 0x80000000
    name = LOCK_COMMANDS.get(cmd & 0x7FFFFFFF, f"cmd {cmd & 0x7FFFFFFF}")
    body = msg[8:].rstrip(b"\0")
    if (cmd & 0x7FFFFFFF) == 5 and not reply:
        text = f"local time 0x{u32(msg, 12):08x}"  # offset 8 is 4 zero bytes
    else:
        text = body.decode("latin-1").replace("\0", " | ")
    return f"LOCK {name}{' reply' if reply else ''}: {text}"


# --------------------------------------------------------------------------- capture reading


@dataclass
class Event:
    frame: int
    time: float
    text: str
    kind: str  # marker / uds / write / vci / lock
    stream: str = ""
    to_vci: bool = False
    raw: bytes = b""  # the whole message after the length field (empty for markers)

    def as_json(self) -> dict:
        """One `messages.jsonl` record: the full message, nothing truncated."""
        rec: dict = {
            "frame": self.frame,
            "time": round(self.time, 6),
            "kind": self.kind,
        }
        if self.kind == "marker":
            rec["text"] = self.text
            return rec
        rec |= {
            "channel": "lock" if self.kind == "lock" else "vci",
            "stream": int(self.stream),
            "dir": "to_vci" if self.to_vci else "from_vci",
            "len": len(self.raw),
            "hex": self.raw.hex(),
            "text": self.text,
        }
        return rec


def read_capture(pcap: Path, keylog: Path | None, tshark: str) -> list[Event]:
    cmd = [tshark, "-r", str(pcap), "--disable-protocol", "rdpmt"]
    if keylog:
        cmd += ["-o", f"tls.keylog_file:{keylog}"]
    cmd += [
        "-Y",
        DISPLAY_FILTER,
        "-T", "fields",
        "-e", "frame.number", "-e", "frame.time_relative", "-e", "tcp.stream",
        "-e", "tcp.srcport", "-e", "tcp.dstport", "-e", "data.data", "-e", "tcp.payload",
        "-e", "udp.payload",
    ]  # fmt: skip
    out = subprocess.run(cmd, capture_output=True, text=True, check=True).stdout

    events: list[Event] = []
    bufs: dict[tuple[str, str], bytearray] = {}
    decoders: dict[str, VciDecoder] = {}
    last_marker: tuple[str, float] = ("", -1.0)
    for line in out.splitlines():
        f = (line.split("\t") + [""] * 8)[:8]
        frame, t, stream, sport, dport, data, payload, udp = f
        frame_no, ts = int(frame), float(t)
        if udp:
            text = bytes.fromhex(udp).decode("latin-1")
            # The loopback capture shows each marker twice within microseconds; a marker
            # text can legitimately repeat later (e.g. "connect" after a reconnect).
            if last_marker[0] != text or ts - last_marker[1] > 0.5:
                events.append(Event(frame_no, ts, text, "marker"))
            last_marker = (text, ts)
            continue
        if LOCK_PORT in (int(sport), int(dport)) and payload:
            raw = bytes.fromhex(payload)
            key = (stream, sport)
        elif data:
            raw = b"".join(bytes.fromhex(c) for c in data.split(","))
            key = (stream, sport)
        else:
            continue
        buf = bufs.setdefault(key, bytearray())
        buf += raw
        to_vci = int(dport) in (VCI_PORT, LOCK_PORT)
        arrow = "->" if to_vci else "<-"
        is_lock = LOCK_PORT in (int(sport), int(dport))
        while len(buf) >= 4:
            n = u32(buf, 0)
            if is_lock:  # lock-channel length includes the length field itself
                if n < 8 or len(buf) < n:
                    break
                msg, del_n = bytes(buf[4:n]), n
            else:
                if len(buf) < 4 + n:
                    break
                msg, del_n = bytes(buf[4 : 4 + n]), 4 + n
            del buf[:del_n]
            if is_lock:
                text = f"{arrow} {decode_lock(msg)}"
                events.append(Event(frame_no, ts, text, "lock", stream, to_vci, msg))
                continue
            if not msg:
                # Empty message: seen once from the VNCI before it stopped answering
                # (FINDINGS 8.6), then echoed as a keep-alive by ODIS.
                events.append(
                    Event(frame_no, ts, f"{arrow} empty message", "vci", stream, to_vci)
                )
                continue
            dec = decoders.setdefault(stream, VciDecoder())
            text, is_uds, is_write = dec.decode(msg, to_vci)
            kind = "write" if is_write else ("uds" if is_uds else "vci")
            events.append(
                Event(frame_no, ts, f"{arrow} {text}", kind, stream, to_vci, msg)
            )
    return events


def main() -> None:
    ap = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    ap.add_argument(
        "path",
        type=Path,
        help="capture folder (with *.pcapng and all_tls_keys.log) or a .pcapng",
    )
    ap.add_argument(
        "--keylog",
        type=Path,
        help="TLS key log (default: all_tls_keys.log next to the capture)",
    )
    ap.add_argument(
        "--all",
        action="store_true",
        help="show every VCI and lock message, not only UDS",
    )
    ap.add_argument(
        "--out", type=Path, help="write the timeline to this file instead of stdout"
    )
    ap.add_argument(
        "--jsonl",
        type=Path,
        help="also write every message in full (markers, lock, VCI) as JSON lines",
    )
    ap.add_argument("--tshark", default=TSHARK)
    args = ap.parse_args()

    if args.path.is_dir():
        pcaps = sorted(args.path.glob("*.pcapng"))
        if len(pcaps) != 1:
            sys.exit(f"expected exactly one .pcapng in {args.path}, found {len(pcaps)}")
        pcap = pcaps[0]
    else:
        pcap = args.path
    keylog = args.keylog or pcap.parent / "all_tls_keys.log"
    if not keylog.exists():
        print(
            f"warning: no TLS key log ({keylog}); the 4500 channel stays encrypted",
            file=sys.stderr,
        )
        keylog = None

    events = read_capture(pcap, keylog, args.tshark)
    if args.jsonl:
        with args.jsonl.open("w", encoding="utf-8") as fh:
            for e in events:
                fh.write(json.dumps(e.as_json()) + "\n")
        print(f"wrote {args.jsonl} ({len(events)} records)")
    shown = [e for e in events if args.all or e.kind in ("marker", "uds", "write")]
    lines = [f"# {pcap.name}  key log: {keylog.name if keylog else 'none'}"]
    for e in shown:
        if e.kind == "marker":
            lines.append(f"{e.frame:>7} {e.time:9.3f}  ===== {e.text}")
        else:
            lines.append(f"{e.frame:>7} {e.time:9.3f}  {e.text}")
    writes = [e for e in events if e.kind == "write"]
    uds_count = sum(1 for e in events if e.kind in ("uds", "write"))
    lines.append(f"# {uds_count} UDS messages, {len(writes)} non-read-only requests")
    text = "\n".join(lines) + "\n"
    if args.out:
        args.out.write_text(text, encoding="utf-8")
        print(f"wrote {args.out} ({len(shown)} lines)")
    else:
        sys.stdout.reconfigure(encoding="utf-8")
        sys.stdout.write(text)


if __name__ == "__main__":
    main()
