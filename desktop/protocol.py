"""trattoonwan v1. All wire integers and floats use network byte order."""

import datetime
import hashlib
import ipaddress
import math
import os
import re
import secrets
import shutil
import socket
import ssl
import struct
import tempfile
import threading
import time
from pathlib import Path

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from PySide6.QtCore import QBuffer, QByteArray, QIODevice, Qt
from PySide6.QtGui import QImageReader, QPainterPath

PDF_ROOT = Path.home() / "TrattoOnWAN" / "PDF"
LOCAL_RANGES = tuple(
    map(
        ipaddress.ip_network,
        ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16"),
    )
)


def local(address):
    return any(address in net for net in LOCAL_RANGES)


PORT = 35733
MAX = 24 * 1024 * 1024


def frame(body):
    return struct.pack(">I", len(body)) + body


def read_exact(sock, n):
    b = bytearray()
    while len(b) < n:
        p = sock.recv(n - len(b))
        if not p:
            raise EOFError()
        b.extend(p)
    return bytes(b)


def read_frame(sock):
    (n,) = struct.unpack(">I", read_exact(sock, 4))
    if n < 1 or n > 65536:
        raise ValueError("frame")
    return read_exact(sock, n)


class Reader:
    def __init__(self, b):
        self.b = b
        self.pos = 0

    def take(self, fmt):
        value = struct.unpack_from(">" + fmt, self.b, self.pos)
        self.pos += struct.calcsize(">" + fmt)
        if any(
            isinstance(v, float) and (not math.isfinite(v) or abs(v) > 1000000)
            for v in value
        ):
            raise ValueError("coordinates")
        return value


def decode(body):
    r = Reader(body)
    (t,) = r.take("B")
    if t == 1:
        w, h, n = r.take("iii")
        if not (0 < w <= 32000 and 0 < h <= 32000 and 0 <= n <= 256):
            raise ValueError("view")
        if len(body) != 13 + n * struct.calcsize(">iffffIIBi"):
            raise ValueError("viewport length")
        pages = [r.take("iffffIIBi") for _ in range(n)]
        if any(
            not (0 < z <= 200 and 0 < height <= 100000)
            for _, _, _, z, height, *_ in pages
        ):
            raise ValueError("page geometry")
        return (1, w, h, pages)
    if t == 2:
        page, local, action, col, size, pen, n = r.take("iiBIfBH")
        if action > 3 or pen > 4 or not 0 < size <= 1000 or len(body) != r.pos + n * 12:
            raise ValueError("stroke")
        return (
            2,
            page,
            local,
            action,
            col,
            size,
            pen,
            [r.take("fff") for _ in range(n)],
        )
    if t == 3:
        page, rem, add, retire = r.take("iiii")
        if not 0 <= min(rem, add, retire) or max(rem, add, retire) > 200000:
            raise ValueError("counts")
        removed = [r.take("q")[0] for _ in range(rem)]
        done = [r.take("i")[0] for _ in range(retire)]
        shapes = []
        for _ in range(add):
            id_, color, pen, n = r.take("qIBi")
            if not 0 <= n <= 100000:
                raise ValueError("paths")
            path = QPainterPath()
            path.setFillRule(Qt.FillRule.WindingFill)
            for _ in range(n):
                (count,) = r.take("i")
                if not 0 <= count <= 2000000:
                    raise ValueError("outline")
                if not count:
                    continue
                path.moveTo(*r.take("ff"))
                for _ in range(1, count):
                    path.lineTo(*r.take("ff"))
                path.closeSubpath()
            shapes.append((id_, color, pen, path))
        return (3, page, removed, done, shapes)
    if t in (4, 12):
        (page,) = r.take("i")
        if len(body) == 5:
            return (4, page, None)
        buf = QBuffer()
        buf.setData(QByteArray(body[5:]))
        buf.open(QIODevice.OpenModeFlag.ReadOnly)
        reader = QImageReader(buf, b"png" if t == 12 else b"jpeg")
        dim = reader.size()
        if (
            dim.isEmpty()
            or max(dim.width(), dim.height()) > 10000
            or dim.width() * dim.height() > 9000000
        ):
            raise ValueError("dimensions")
        image = reader.read()
        if image.isNull():
            raise ValueError("image")
        return (4, page, image)
    if t == 7:
        (kind,) = r.take("B")
        if kind == 0:
            return (7, None)
        x, y, radius, density, color = r.take("ffffI")
        if kind > 4 or not 0 <= radius <= 10000 or not 0 < density <= 100:
            raise ValueError("cursor")
        return (7, (kind, x, y, radius, density, color))
    if t == 6:
        return (6, *r.take("ffi"))
    raise ValueError("message")


class PDFStore:
    def __init__(self, root=None):
        self.root = root or PDF_ROOT
        self.root.mkdir(mode=0o700, parents=True, exist_ok=True)
        self.part = None
        self.stream = None
        self.total = 0
        self.received = 0
        self.hash = hashlib.sha256()

    def offer(self, data):
        if self.total or len(data) < 41 or len(data) > 512:
            raise ValueError("invalid offer")
        (self.total,) = struct.unpack_from(">Q", data, 1)
        if not 0 < self.total <= 4294967296:
            raise ValueError("invalid file length")
        self.digest = data[9:41].hex()
        title = data[41:].decode("utf-8", "replace")
        title = re.sub(r"[^\w .()（）-]", "_", title).strip(". ")[:48] or "Tratto"
        title = re.sub(r"(?i)[.]pdf$", "", title)
        suffix = "--" + self.digest[:20] + ".pdf"
        self.final = self.root / ("Tratto-" + title + suffix)
        for path in self.root.glob("*" + suffix):
            if (
                path.is_symlink()
                or not path.is_file()
                or path.stat().st_size != self.total
            ):
                continue
            with path.open("rb") as f:
                actual = hashlib.file_digest(f, "sha256").hexdigest()
            if actual == self.digest:
                self.final = path
                return True
        if shutil.disk_usage(self.root).free < self.total + 256 * 1024 * 1024:
            raise OSError("disk space")
        self.stream = tempfile.NamedTemporaryFile(
            dir=self.root, prefix=".incoming-", suffix=".part", delete=False
        )
        self.part = Path(self.stream.name)
        return False

    def feed(self, data):
        if not self.stream or self.received + len(data) > self.total:
            raise ValueError("unexpected chunk")
        self.stream.write(data)
        self.hash.update(data)
        self.received += len(data)

    def commit(self):
        if (
            not self.stream
            or self.received != self.total
            or self.hash.hexdigest() != self.digest
        ):
            raise ValueError("incomplete PDF")
        self.stream.flush()
        os.fsync(self.stream.fileno())
        self.stream.close()
        self.stream = None
        with self.part.open("rb") as f:
            if b"%PDF-" not in f.read(1024):
                raise ValueError("not a PDF")
        if self.final.exists():
            self.final = self.root / (
                "Tratto-" + secrets.token_hex(4) + "--" + self.digest[:20] + ".pdf"
            )
        os.link(self.part, self.final)
        self.cleanup()
        return self.final

    def cleanup(self):
        if self.stream:
            self.stream.close()
        if self.part:
            self.part.unlink(missing_ok=True)
        self.part = self.stream = None


def identity():
    """Generate an ephemeral TLS identity for this listening session."""
    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "trattoonwan")])
    now = datetime.datetime.now(datetime.UTC)
    cert = (
        x509.CertificateBuilder()
        .subject_name(name)
        .issuer_name(name)
        .public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - datetime.timedelta(days=1))
        .not_valid_after(now + datetime.timedelta(days=30))
        .add_extension(x509.BasicConstraints(ca=False, path_length=None), critical=True)
        .add_extension(
            x509.ExtendedKeyUsage([x509.ExtendedKeyUsageOID.SERVER_AUTH]),
            critical=False,
        )
        .sign(key, hashes.SHA256())
    )
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_3
    with tempfile.TemporaryDirectory() as folder:
        pem = Path(folder) / "server.pem"
        pem.write_bytes(
            cert.public_bytes(serialization.Encoding.PEM)
            + key.private_bytes(
                serialization.Encoding.PEM,
                serialization.PrivateFormat.PKCS8,
                serialization.NoEncryption(),
            )
        )
        ctx.load_cert_chain(pem)
    return ctx, cert.public_bytes(serialization.Encoding.DER)


class Listener:
    def __init__(self, interface, deliver, root=PDF_ROOT, port=PORT):
        if not local(interface.ip) and not interface.ip.is_loopback:
            raise ValueError("local IP required")
        self.network = interface.network
        self.root = root
        self.deliver = deliver
        self.pin = "%06d" % secrets.randbelow(1000000)
        self.bad = 0
        self.ctx, self.der = identity()
        self.fingerprint = hashlib.sha256(self.der).digest()[:8].hex(" ", 2).upper()
        self.stopped = threading.Event()
        self.active = None
        self.sock = socket.socket()
        try:
            if os.name == "nt":
                self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
            else:
                self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            self.sock.bind((str(interface.ip), port))
            self.sock.listen(3)
            self.sock.settimeout(0.5)
        except Exception:
            self.sock.close()
            raise

    def stop(self):
        self.stopped.set()
        self.sock.close()
        active = self.active
        if active:
            try:
                active.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def loop(self):
        while not self.stopped.is_set():
            try:
                raw, addr = self.sock.accept()
            except TimeoutError:
                continue
            except OSError:
                break
            with raw:
                peer = ipaddress.ip_address(addr[0])
                if peer not in self.network or not (local(peer) or peer.is_loopback):
                    continue
                try:
                    self.active = raw
                    raw.settimeout(75)
                    raw.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                    raw.sendall(frame(self.der))
                    with self.ctx.wrap_socket(
                        raw, server_side=True, do_handshake_on_connect=False
                    ) as tls:
                        self.active = tls
                        if self.stopped.is_set():
                            break
                        tls.do_handshake()
                        self.client(tls)
                except (EOFError, OSError, ValueError, struct.error, IndexError):
                    pass
                finally:
                    self.active = None

    def client(self, s):
        s.settimeout(6)
        hello = read_frame(s)
        if hello[:5] != b"TOW01" or not secrets.compare_digest(
            hello[5:], self.pin.encode()
        ):
            self.bad += 1
            if self.bad >= 5:
                self.pin = "%06d" % secrets.randbelow(1000000)
                self.deliver(("closed", self.pin))
                self.bad = 0
            time.sleep(1)
            return
        self.bad = 0
        s.sendall(frame(b"OK"))
        self.deliver(("connected",))
        buf = bytearray()
        store = None
        progress = -1
        try:
            while not self.stopped.is_set():
                data = read_frame(s)
                t = data[0]
                if t == 5 and len(data) == 9:
                    s.sendall(frame(data))
                    continue
                if t == 9:
                    if store:
                        raise ValueError("multiple files")
                    try:
                        store = PDFStore(self.root)
                        cached = store.offer(data)
                    except OSError:
                        s.sendall(frame(bytes([9, 2])))
                        raise
                    s.sendall(frame(bytes([9, 0 if cached else 1])))
                    if cached:
                        self.deliver(("pdf", store.final, True))
                    else:
                        self.deliver(("progress", 0))
                    continue
                if t == 10:
                    if not store:
                        raise ValueError("no metadata")
                    store.feed(data[1:])
                    pct = int(store.received * 100 / store.total)
                    if pct != progress:
                        progress = pct
                        self.deliver(("progress", pct))
                    continue
                if t == 11:
                    if not store:
                        raise ValueError("no metadata")
                    self.deliver(("pdf", store.commit(), False))
                    continue
                if t == 8:
                    buf.extend(data[2:])
                    if len(buf) > MAX:
                        raise ValueError("size")
                    if not data[1]:
                        continue
                    data = bytes(buf)
                    buf.clear()
                self.deliver(decode(data))
        finally:
            if store:
                try:
                    store.cleanup()
                except OSError:
                    pass
            self.pin = "%06d" % secrets.randbelow(1000000)
            self.deliver(("closed", self.pin))
