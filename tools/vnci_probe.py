"""VNCI TLS probe: can a non-ODIS client open the diagnostic channel (TCP 4500)?

Run with ODIS-E closed, laptop on the VNCI hotspot. Sends nothing to the car.

What it does (mirrors ODIS, see docs/FINDINGS.md section 6.4):
  1. TCP 6154: LOCK REQUEST, set clock (cmd 5, as ODIS does), REQUEST MODULES.
  2. TCP 4500: TLS handshake without a client certificate and without verifying the
     server, SNI "server" like ODIS. Saves the VNCI's certificate chain (public certs only)
     and the TLS secrets of this probe session (so the capture of the probe can be decrypted).
  3. Waits a few seconds for anything the VNCI sends first. Sends NO application data.
  4. Closes TLS, LOCK RELEASE.

Usage:
  .venv\\Scripts\\python.exe tools\\vnci_probe.py --out captures\\00b_tls [--host 192.168.61.54]
"""

import argparse
import datetime as dt
import hashlib
import json
import secrets
import socket
import ssl
import struct
import time
from pathlib import Path

LOCK_PORT = 6154
TLS_PORT = 4500
FRAME_LEN = 0xAF  # every lock-channel message is 175 bytes, length included

CMD_LOCK_REQUEST = 0
CMD_LOCK_RELEASE = 1
CMD_LOCK_SIGN = 2
CMD_REQUEST_MODULES = 3
CMD_SET_TIME = 5


class Log:
    def __init__(self, path: Path):
        self.path = path
        self.lines: list[str] = []

    def __call__(self, msg: str) -> None:
        line = f"{dt.datetime.now():%H:%M:%S.%f}"[:-3] + "  " + msg
        print(line)
        self.lines.append(line)
        self.path.write_text("\n".join(self.lines) + "\n", encoding="utf-8")


def lock_frame(cmd: int, param: int, body: bytes) -> bytes:
    frame = struct.pack(">III", FRAME_LEN, cmd, param) + body
    if len(frame) > FRAME_LEN:
        raise ValueError("lock frame body too long")
    return frame.ljust(FRAME_LEN, b"\0")


def recv_exact(sock: socket.socket, n: int) -> bytes:
    buf = b""
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise ConnectionError(f"connection closed after {len(buf)} of {n} bytes")
        buf += chunk
    return buf


def lock_call(
    sock: socket.socket, log: Log, cmd: int, param: int, body: bytes
) -> bytes:
    req = lock_frame(cmd, param, body)
    log(f"lock  -> cmd={cmd} param=0x{param:x} body={body!r}")
    sock.sendall(req)
    hdr = recv_exact(sock, 4)
    (length,) = struct.unpack(">I", hdr)
    rest = recv_exact(sock, length - 4)
    rcmd, rparam = struct.unpack(">II", rest[:8])
    rbody = rest[8:].rstrip(b"\0")
    log(f"lock  <- len={length} cmd=0x{rcmd:08x} param=0x{rparam:x} body={rbody!r}")
    return rbody


def local_epoch_seconds() -> int:
    # ODIS sends local wall-clock time encoded as if it were UTC (FINDINGS 6.4).
    now = dt.datetime.now()
    return int(now.replace(tzinfo=dt.UTC).timestamp())


def describe_cert(der: bytes) -> dict:
    info: dict = {"sha256": hashlib.sha256(der).hexdigest(), "der_len": len(der)}
    try:
        from cryptography import x509

        c = x509.load_der_x509_certificate(der)
        info.update(
            subject=c.subject.rfc4514_string(),
            issuer=c.issuer.rfc4514_string(),
            not_before=f"{c.not_valid_before_utc:%Y-%m-%d}",
            not_after=f"{c.not_valid_after_utc:%Y-%m-%d}",
            key=f"{type(c.public_key()).__name__} {getattr(c.public_key(), 'key_size', '')}",
        )
    except Exception as e:  # noqa: BLE001 - informational only
        info["parse_error"] = str(e)
    return info


def tls_probe(host: str, out: Path, log: Log, result: dict) -> None:
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.keylog_filename = str(out / "probe_tls_keys.log")

    raw = socket.create_connection((host, TLS_PORT), timeout=10)
    log(f"tcp   connected to {host}:{TLS_PORT} from {raw.getsockname()}")
    try:
        tls = ctx.wrap_socket(
            raw, server_hostname="server", do_handshake_on_connect=False
        )
        try:
            tls.do_handshake()
        except ssl.SSLError as e:
            log(f"tls   HANDSHAKE FAILED: {e!r}")
            result["handshake"] = f"failed: {e}"
            return
        result["handshake"] = "ok"
        result["tls_version"] = tls.version()
        result["cipher"] = tls.cipher()
        log(f"tls   handshake ok: {tls.version()} {tls.cipher()}")

        chain = tls.get_unverified_chain()  # DER bytes, Python 3.13+
        result["server_chain"] = []
        for i, der in enumerate(chain):
            (out / f"vnci_cert_{i}.der").write_bytes(der)
            d = describe_cert(der)
            result["server_chain"].append(d)
            log(
                f"tls   cert[{i}] {d.get('subject')} issued by {d.get('issuer')} ({d.get('key')})"
            )

        # In TLS 1.3 a missing client certificate is only reported after the handshake,
        # as an alert on the first read. Wait and see what arrives; never send data.
        tls.settimeout(5)
        try:
            data = tls.recv(4096)
            if data:
                log(f"tls   VNCI sent {len(data)} bytes first: {data[:64].hex(' ')}")
                result["first_server_data"] = data.hex()
            else:
                log("tls   VNCI closed the connection without data")
                result["after_handshake"] = "closed"
        except TimeoutError:
            log("tls   no data and no alert within 5 s (connection stays open)")
            result["after_handshake"] = "open, silent"
        except ssl.SSLError as e:
            log(f"tls   alert after handshake: {e!r}")
            result["after_handshake"] = f"alert: {e}"
        except OSError as e:
            # e.g. reset: typical when the server wanted a client certificate
            log(f"tls   connection dropped after handshake: {e!r}")
            result["after_handshake"] = f"dropped: {e}"
        try:
            tls.unwrap()
        except (ssl.SSLError, OSError):
            pass
        tls.close()
    finally:
        raw.close()


def main() -> None:
    ap = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    ap.add_argument(
        "--host", default="192.168.61.54", help="VNCI IP (default from FINDINGS)"
    )
    ap.add_argument("--out", required=True, type=Path, help="output folder")
    args = ap.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    log = Log(args.out / "probe_log.txt")
    result: dict = {
        "host": args.host,
        "start": f"{dt.datetime.now():%Y-%m-%d %H:%M:%S}",
    }

    sid = secrets.token_hex(4).upper()
    log(f"probe start, host={args.host}, SID={sid}")
    lock = socket.create_connection((args.host, LOCK_PORT), timeout=5)
    locked = False
    try:
        body = lock_call(
            lock, log, CMD_LOCK_REQUEST, 15000, f"LOCK REQUEST;SID={sid}".encode()
        )
        result["lock_request"] = body.decode("latin-1")
        locked = b"accepted" in body
        if not locked:
            log(
                "lock  NOT accepted, skipping TLS (is ODIS or another client connected?)"
            )
            return
        # ODIS layout (00_smoke frame 4423): 4 zero bytes, then the time.
        lock_call(
            lock, log, CMD_SET_TIME, 0, struct.pack(">II", 0, local_epoch_seconds())
        )
        body = lock_call(
            lock, log, CMD_REQUEST_MODULES, 0, f"REQUEST MODULES;SID={sid}".encode()
        )
        result["modules"] = body.decode("latin-1")

        try:
            tls_probe(args.host, args.out, log, result)
        except OSError as e:
            log(f"tls   connection error: {e!r}")
            result["handshake"] = f"connect error: {e}"

        body = lock_call(lock, log, CMD_LOCK_SIGN, 0, f"LOCK SIGN;SID={sid}".encode())
        result["lock_sign_after_tls"] = body.decode("latin-1")
    finally:
        if locked:
            try:
                lock_call(
                    lock, log, CMD_LOCK_RELEASE, 0, f"LOCK RELEASE;SID={sid}".encode()
                )
            except OSError as e:
                log(f"lock  release failed: {e!r}")
        lock.close()
        time.sleep(0.2)
        (args.out / "probe_result.json").write_text(
            json.dumps(result, indent=2), encoding="utf-8"
        )
        log("probe done")


if __name__ == "__main__":
    main()
