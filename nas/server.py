# SPDX-License-Identifier: GPL-3.0-or-later
"""Two-device HTTPS transport for Wanxiang Lite Rime user dictionary snapshots."""
import argparse
import base64
import hashlib
import io
import ipaddress
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import ssl
import subprocess
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MAX_BYTES = 16 * 1024 * 1024
ROLES = ("pc", "phone")
LAN = tuple(map(ipaddress.ip_network, ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")))
DICT = "wanxiang_lite"


def private(ip):
    return any(ipaddress.IPv4Address(ip) in network for network in LAN)


def atomic(path, data):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as tmp:
        try:
            tmp.write(data)
            tmp.flush()
            os.fsync(tmp.fileno())
            tmp.close()
            os.replace(tmp.name, path)
        finally:
            tmp.close()
            Path(tmp.name).unlink(missing_ok=True)


def write_json(path, obj):
    atomic(path, (json.dumps(obj, separators=(",", ":")) + "\n").encode())


def openssl():
    binary = shutil.which("openssl")
    if not binary and os.name == "nt":
        binary = str(Path(os.environ["ProgramFiles"]) / "Git/usr/bin/openssl.exe")
    return binary or "openssl"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def setup(data, host, port, rotate=False):
    private_dir = data / "private"
    pairing = data / "pairing"
    private_dir.mkdir(parents=True, exist_ok=True, mode=0o700)
    pairing.mkdir(exist_ok=True, mode=0o700)
    cert = private_dir / "server.crt"
    key = private_dir / "server.key"
    state = private_dir / "identity.json"
    if state.exists() and not rotate:
        identity = json.loads(state.read_bytes())
        if (identity["host"], identity["port"]) != (host, port):
            raise ValueError("Endpoint changed; rotate before starting")
        if identity["cert_sha256"] != digest(cert.read_bytes()):
            raise ValueError("Unexpected certificate")
        return identity["auth"]
    if not rotate and (cert.exists() or key.exists() or any(pairing.glob("*.rimepair"))):
        raise ValueError("Incomplete first start; rotate before starting")
    with tempfile.TemporaryDirectory(dir=private_dir) as tmp:
        pem = Path(tmp) / "cert.pem"
        secret = Path(tmp) / "key.pem"
        subprocess.run([
            openssl(), "req", "-x509", "-newkey", "rsa:3072", "-nodes",
            "-sha256", "-days", "1095", "-subj", "/CN=Rime NAS Sync",
            "-addext", "subjectAltName=IP:" + host,
            "-addext", "basicConstraints=critical,CA:FALSE",
            "-addext", "keyUsage=critical,digitalSignature,keyEncipherment",
            "-addext", "extendedKeyUsage=serverAuth",
            "-keyout", str(secret), "-out", str(pem)
        ], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        atomic(key, secret.read_bytes())
        atomic(cert, pem.read_bytes())
    der = ssl.PEM_cert_to_DER_cert(cert.read_text(encoding="ascii"))
    auth = {}
    for role in ROLES:
        token = secrets.token_hex(32)
        auth[role] = digest(("Bearer " + token).encode())
        write_json(pairing / (role + ".rimepair"), {
            "version": 1, "role": role, "host": host, "port": port,
            "dictionary": DICT, "token": token,
            "certificate": base64.b64encode(der).decode("ascii")
        })
    # Final marker. The server only needs hashes, so users may remove pairing files.
    write_json(state, {"host": host, "port": port, "auth": auth, "cert_sha256": digest(cert.read_bytes())})
    return auth


def inspect_snapshot(data):
    if not 50 < len(data) <= MAX_BYTES or b"\x00" in data:
        raise ValueError()
    if not data.startswith(b"# Rime user dictionary") or not data.endswith(b"\n"):
        raise ValueError()
    data.decode("utf-8")
    user = db = None
    count = 0
    lines = io.BytesIO(data)
    for raw in lines:
        line = raw.rstrip(b"\r\n")
        if line.startswith(b"#@/user_id\t"):
            if user is not None or lines.tell() > 1024:
                raise ValueError()
            user = line.split(b"\t", 1)[1]
        elif line.startswith(b"#@/db_name\t"):
            if db is not None or lines.tell() > 512:
                raise ValueError()
            db = line.split(b"\t", 1)[1]
        elif line and not line.startswith(b"#"):
            if b"\t" not in line:
                raise ValueError()
            count += 1
    if db != DICT.encode() or not user or not re.fullmatch(rb"[a-zA-Z0-9_-]{1,80}", user):
        raise ValueError()
    if re.fullmatch(rb"(?i)CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]", user):
        raise ValueError()
    return user.lower(), count


class Snapshots:
    def __init__(self, data):
        self.root = data / "snapshots"
        self.root.mkdir(mode=0o700, exist_ok=True)
        self.lock = threading.Lock()

    def get(self, role):
        path = self.root / (role + ".txt")
        return path.read_bytes() if path.exists() else None

    def accept(self, role, peer, body):
        owner, count = inspect_snapshot(body)
        with self.lock:
            old = self.get(role)
            if old == body:
                return 200
            other = self.get(peer)
            if other and inspect_snapshot(other)[0] == owner:
                return 409
            if old:
                identity, size = inspect_snapshot(old)
                if identity != owner or (size and not count) or (size > 100 and count * 2 < size):
                    return 409
                # Keep the last 14 distinct revisions for each protected role.
                folder = self.root / "history"
                folder.mkdir(mode=0o700, exist_ok=True)
                backups = sorted(folder.glob(role + "-*.bak"))
                revision = int(backups[-1].stem.split("-")[-1]) + 1 if backups else 1
                atomic(folder / f"{role}-{revision:012d}.bak", old)
                for previous in backups[:-13]:
                    previous.unlink()
            atomic(self.root / (role + ".txt"), body)
            return 200


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "RimeSync"
    sys_version = ""

    def log_message(self, *_args):
        pass

    def reply(self, status, data=b""):
        self.close_connection = True
        self.send_response(status)
        self.send_header("Connection", "close")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Type", "application/octet-stream")
        if status != 204:
            self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        if data:
            self.wfile.write(data)

    def forbidden(self):
        self.reply(403)
        # A rejected PUT may still have a TLS record in flight. Closing with
        # unread data can reset the TCP connection before the peer sees 403.
        # Never parse or save rejected content. Bound both the read and time.
        size = self.headers.get("Content-Length", "")
        if self.command == "PUT" and re.fullmatch("[0-9]{1,5}", size) and int(size) <= 65536:
            self.connection.settimeout(0.5)
            try:
                self.rfile.read1(int(size))
            except OSError:
                pass

    def exchange(self):
        if self.command == "GET" and self.path == "/ready":
            return self.reply(200, b"ok")
        headers = self.headers.get_all("Authorization", [])
        if len(headers) != 1 or self.path != "/v1/lexicon":
            return self.forbidden()
        presented = digest(headers[0].encode())
        role = next((k for k in ROLES if secrets.compare_digest(self.server.auth[k], presented)), None)
        if not role:
            return self.forbidden()
        peer = "pc" if role == "phone" else "phone"
        store = self.server.store
        if self.command == "GET":
            with store.lock:
                snapshot = store.get(peer)
            if snapshot is None:
                return self.reply(204)
            return self.reply(200, snapshot)
        sizes = self.headers.get_all("Content-Length", [])
        if ("Transfer-Encoding" in self.headers or len(sizes) != 1
                or not re.fullmatch("[0-9]{1,9}", sizes[0])):
            return self.reply(400)
        size = int(sizes[0])
        if not 50 < size <= MAX_BYTES:
            return self.reply(413 if size > MAX_BYTES else 422)
        data = self.rfile.read(size)
        if len(data) != size:
            return self.reply(400)
        try:
            status = store.accept(role, peer, data)
        except ValueError:
            return self.reply(422)
        except OSError:
            return self.reply(503)
        return self.reply(status, digest(data).encode() if status == 200 else b"")

    do_GET = do_PUT = exchange


class Server(ThreadingHTTPServer):
    def __init__(self, address, data, auth):
        self.auth = auth
        self.store = Snapshots(data)
        self.slots = threading.BoundedSemaphore(4)
        self.tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        self.tls.minimum_version = ssl.TLSVersion.TLSv1_2
        self.tls.load_cert_chain(data / "private/server.crt", data / "private/server.key")
        super().__init__(address, Handler)

    def verify_request(self, request, address):
        return private(address[0]) and self.slots.acquire(blocking=False)

    def process_request_thread(self, request, address):
        try:
            request.settimeout(15)
            with self.tls.wrap_socket(request, server_side=True) as secure:
                self.finish_request(secure, address)
        except (OSError, ValueError):
            pass
        finally:
            request.close()
            self.slots.release()

    def handle_error(self, *_args):
        # No request headers, paths, exception text or addresses in system logs.
        pass


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", type=Path, default=Path("/data"))
    parser.add_argument("--host", default=os.environ.get("NAS_HOST"))
    parser.add_argument("--port", type=int, default=os.environ.get("NAS_PORT", "18443"))
    parser.add_argument("--rotate", action="store_true", help="Regenerate credentials and exit")
    args = parser.parse_args()
    if not args.host or not private(args.host) or not 1024 <= args.port <= 65535:
        parser.error("Configure an RFC1918 IPv4 address and a port between 1024 and 65535.")
    os.umask(0o077)
    credentials = setup(args.data, args.host, args.port, args.rotate)
    if args.rotate:
        print("New pairing files generated. Import them on both clients.")
        return
    with Server(("0.0.0.0", args.port), args.data, credentials) as server:
        print("Rime NAS Sync ready. Pairing files are private.", flush=True)
        server.serve_forever()


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, subprocess.SubprocessError, KeyError):
        raise SystemExit("Cannot start. Check IP, port, data permissions, OpenSSL and pairing state.")
