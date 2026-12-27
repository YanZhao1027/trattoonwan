import hashlib
import ipaddress
import os
import queue
import socket
import ssl
import struct
import tempfile
import threading
import unittest
from pathlib import Path

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
from main import Window
from protocol import Listener, PDFStore, decode, frame, local, read_frame
from PySide6.QtCore import QBuffer, QIODevice
from PySide6.QtGui import QColor, QImage, QPainter, QPdfWriter
from PySide6.QtWidgets import QApplication
from viewer import Document

APP = QApplication.instance() or QApplication([])
WHITE = 0xFFFFFFFF
BLUE = 0xFF0055BB
RED = 0xFFEE1133


def pack(fmt, *args):
    return struct.pack(">" + fmt, *args)


def layout(x=-250, y=0, z=2, w=1350, h=900, ph=1414, pdf=-1):
    return decode(
        pack("BiiiiffffIIBi", 1, w, h, 1, 1, x, y, z, ph, WHITE, 0xFFDDDDDD, 0, pdf)
    )


def render(doc, w=1600, h=900, dpr=1):
    image = QImage(w * dpr, h * dpr, QImage.Format.Format_RGB32)
    image.setDevicePixelRatio(dpr)
    image.fill(0)
    with QPainter(image) as p:
        doc.draw(p, w, h)
    return image


class Projection(unittest.TestCase):
    def setUp(self):
        self.doc = Document()
        self.doc.apply(layout())
        self.addCleanup(self.doc.close)

    def test_equal_height(self):
        self.doc.apply(layout(-1550, -700, 6, 3096, 2064))
        s, x, y = self.doc.transform(3840, 2160)
        self.assertAlmostEqual(s * 2064, 2160)
        self.assertAlmostEqual(x, 300)
        self.assertAlmostEqual(y, 0)
        self.assertEqual(self.doc.transform(1548, 1200), (0.5, 0, 84))

    def test_edges_and_hover(self):
        for x, offset in ((-100, 100), (0, 0), (-500, 250), (-250, 125)):
            self.doc.apply(layout(x, z=1.85))
            self.assertAlmostEqual(self.doc.transform(1600, 900)[1], offset, places=3)
            self.doc.apply(decode(pack("BBffffI", 7, 1, 250, 350, 7, 2, BLUE)))
            img = render(self.doc)
            for col in (3, 1596):
                self.assertEqual(img.pixel(col, 450), WHITE)
            self.assertEqual(img.pixel(250 + offset, 350), BLUE)
            self.doc.apply(decode(bytes([7, 0])))
            self.assertEqual(render(self.doc).pixel(250 + offset, 350), WHITE)

    def test_live_commit_undo(self):
        self.doc.apply(layout(x=0, z=2))
        live = decode(pack("BiiBIfBHfff", 2, 1, 17, 0, RED, 6, 1, 1, 400, 200, 0.9))
        rect = self.doc.damage(live, 1600, 900)
        self.assertLess(rect[2], 50)
        self.doc.apply(live)
        self.assertEqual(render(self.doc).pixel(800, 400), RED)
        data = pack("BiiiiiqIBii", 3, 1, 0, 1, 1, 17, 24, BLUE, 1, 1, 4)
        data += pack("ffffffff", 390, 190, 410, 190, 410, 210, 390, 210)
        self.doc.apply(decode(data))
        self.assertFalse(self.doc.pages[1].temp)
        self.assertEqual(render(self.doc, dpr=2).pixel(1600, 800), BLUE)
        self.assertEqual(self.doc.pages[1].cache[1].width(), 3200)
        self.doc.apply(layout(x=-1000, y=-500, z=4))
        self.assertEqual(render(self.doc).pixel(725, 300), BLUE)
        self.doc.apply(decode(pack("Biiiiq", 3, 1, 1, 0, 0, 24)))
        self.assertEqual(render(self.doc).pixel(725, 300), WHITE)

    def test_pdf_reveals_both_sides(self):
        with tempfile.TemporaryDirectory() as tmp:
            file = Path(tmp) / "page.pdf"
            writer = QPdfWriter(str(file))
            writer.setResolution(100)
            with QPainter(writer) as p:
                r = writer.pageLayout().fullRectPixels(100)
                p.setWindow(0, 0, 1000, 1414)
                p.setViewport(0, 0, r.width(), r.height())
                p.fillRect(-200, -200, 1500, 2000, QColor("#0055bb"))
                p.fillRect(400, 0, 200, 1414, QColor("#ee1133"))
            del writer
            self.doc.load(file)
            self.doc.apply(layout(x=-325, z=2, pdf=0))
            im = render(self.doc)
            self.assertEqual(im.pixel(10, 350), BLUE)
            self.assertEqual(im.pixel(800, 350), RED)
            self.assertEqual(im.pixel(1590, 350), BLUE)
            self.doc.apply(layout(x=-7425, y=-8000, z=16, pdf=0))
            im = render(self.doc)
            self.assertEqual(im.pixel(800, 350), RED)
            self.assertEqual(self.doc.pages[1].cache[1].width(), 1600)
            self.doc.close()

    def test_backgrounds_and_cancel(self):
        im = QImage(20, 30, QImage.Format.Format_ARGB32)
        im.fill(QColor("#0055bb"))
        for fmt, kind in (("PNG", 12), ("JPEG", 4)):
            buf = QBuffer()
            buf.open(QIODevice.OpenModeFlag.WriteOnly)
            self.assertTrue(im.save(buf, fmt))
            self.doc.apply(decode(pack("Bi", kind, 1) + bytes(buf.data())))
            self.assertGreater(render(self.doc).pixelColor(500, 500).blue(), 150)
        for action in (0, 3):
            self.doc.apply((2, 1, 3, action, RED, 5, 0, [(1, 1, 1)]))
        self.assertFalse(self.doc.pages[1].temp)

    def test_bounds(self):
        with self.assertRaises(ValueError):
            layout(z=0)
        with self.assertRaises(ValueError):
            layout(x=float("nan"))
        with self.assertRaises(ValueError):
            decode(pack("Biiii", 3, 1, -1, 0, 0))
        self.assertFalse(local(ipaddress.ip_address("8.8.8.8")))
        self.assertTrue(local(ipaddress.ip_address("192.168.137.1")))

    def test_window_session(self):
        w = Window()
        w.show()
        w.handle(0, ("connected",))
        w.handle(0, layout())
        w.toggle()
        self.assertTrue(w.isFullScreen())
        w.handle(0, ("closed", "012340"))
        self.assertFalse(w.isFullScreen())
        self.assertEqual(w.pin.text(), "012340")
        self.assertFalse(w.canvas.doc.pages)
        w.stop()
        w.handle(0, ("connected",))
        self.assertEqual(w.stack.currentIndex(), 0)
        w.close()


def offer(data):
    return pack("BQ", 9, len(data)) + hashlib.sha256(data).digest() + b"../CON.pdf"


class Network(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.folder = Path(self.tmp.name)
        self.events = queue.Queue()
        self.peer = Listener(
            ipaddress.ip_interface("127.0.0.1/32"), self.events.put, self.folder, 0
        )
        thread = threading.Thread(target=self.peer.loop, daemon=True)
        thread.start()
        self.addCleanup(thread.join, 2)
        self.addCleanup(self.peer.stop)

    def connect(self, pin):
        raw = socket.create_connection(self.peer.sock.getsockname(), timeout=3)
        der = read_frame(raw)
        self.assertEqual(
            hashlib.sha256(der).digest()[:8].hex(" ", 2).upper(), self.peer.fingerprint
        )
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        ctx.check_hostname = False
        ctx.load_verify_locations(cadata=der)
        ctx.minimum_version = ssl.TLSVersion.TLSv1_3
        tls = ctx.wrap_socket(raw)
        self.assertEqual(tls.getpeercert(binary_form=True), der)
        tls.sendall(frame(b"TOW01" + pin.encode()))
        return tls

    def event(self, kind):
        while True:
            msg = self.events.get(timeout=3)
            if msg[0] == kind:
                return msg

    def test_pin(self):
        with self.connect("invalid") as stream:
            with self.assertRaises((OSError, EOFError)):
                read_frame(stream)
        self.assertTrue(self.events.empty())

    def test_cache_and_chunks(self):
        data = b"%PDF-1.6\n" + bytes(500)
        for cached in (False, True):
            with self.connect(self.peer.pin) as stream:
                self.assertEqual(read_frame(stream), b"OK")
                self.event("connected")
                stream.sendall(frame(offer(data)))
                self.assertEqual(read_frame(stream), bytes([9, 0 if cached else 1]))
                if not cached:
                    stream.sendall(frame(b"\x0a" + data) + frame(b"\x0b"))
                _, path, hit = self.event("pdf")
                self.assertEqual(hit, cached)
                self.assertEqual(path.parent, self.folder)
                self.assertEqual(path.read_bytes(), data)
                stream.sendall(frame(bytes([8, 0, 7])) + frame(bytes([8, 1, 0])))
                self.assertEqual(self.event(7), (7, None))
                ping = pack("Bq", 5, 308)
                stream.sendall(frame(ping))
                self.assertEqual(read_frame(stream), ping)
            self.event("closed")
        self.assertEqual(len(list(self.folder.iterdir())), 1)

    def test_corruption(self):
        store = PDFStore(self.folder)
        store.offer(offer(b"%PDF-1.6"))
        store.feed(b"%PDF-1.7")
        with self.assertRaises(ValueError):
            store.commit()
        store.cleanup()
        self.assertFalse(list(self.folder.iterdir()))


if __name__ == "__main__":
    unittest.main()
