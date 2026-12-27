"""One document transform shared by the paper, local PDF, ink and hover."""

import math

import pypdfium2 as pdfium
from PySide6.QtCore import QPointF, QRectF, Qt
from PySide6.QtGui import QColor, QImage, QPainter, QPainterPath, QPen
from PySide6.QtWidgets import QWidget


def colour(c):
    return QColor.fromRgba(c)


def line(c, width):
    return QPen(
        colour(c),
        width,
        Qt.PenStyle.SolidLine,
        Qt.PenCapStyle.RoundCap,
        Qt.PenJoinStyle.RoundJoin,
    )


def pdf_tile(pdf, index, zoom, left, top, width, height):
    """Render the visible physical pixels only, even when zoomed into a corner."""
    page = pdf[index]
    try:
        pw, ph = page.get_size()
        scale = zoom * 1000 / pw
        full_w, full_h = math.ceil(pw * scale), math.ceil(ph * scale)
        if max(full_w, full_h) > 1000000:
            raise ValueError("PDF dimensions")
        # PDFium crop order is left, bottom, right, top, expressed in page units.
        margins = (
            left,
            max(0, full_h - top - height),
            max(0, full_w - left - width),
            top,
        )
        if left >= full_w or top >= full_h:
            return QImage()
        tile = page.render(
            scale=scale,
            crop=tuple(max(0, m - 0.25) / scale for m in margins),
            force_bitmap_format=pdfium.raw.FPDFBitmap_BGRx,
        )
        try:
            return QImage(
                tile.buffer,
                tile.width,
                tile.height,
                tile.stride,
                QImage.Format.Format_RGB32,
            ).copy()
        finally:
            tile.close()
    finally:
        page.close()


class Page:
    def __init__(self):
        self.strokes = {}
        self.temp = {}
        self.bg = None
        self.cache = None
        self.pdf = None
        self.idx = -1

    def change(self, msg):
        if msg[0] == 2:
            _, _, k, action, color, size, pen, points = msg
            if action == 3:
                self.temp.pop(k, None)
                return
            if action == 0 or k not in self.temp:
                self.temp[k] = (color, size, pen, [])
            self.temp[k][3].extend(points)
        elif msg[0] == 3:
            _, _, removed, done, shapes = msg
            for k in removed:
                self.strokes.pop(k, None)
            for k in done:
                self.temp.pop(k, None)
            # New opaque strokes are already in front. Keep the PDF tile and
            # draw just the authoritative outline. A reorder needs a rebuild.
            if removed or any(k in self.strokes or pen == 3 for k, _, pen, _ in shapes):
                self.cache = None
            elif self.cache and shapes:
                key, image = self.cache
                zoom, left, top = key[:3]
                with QPainter(image) as p:
                    p.translate(-left, -top)
                    p.scale(zoom, zoom)
                    p.setRenderHint(QPainter.RenderHint.Antialiasing)
                    for _, color, _, path in shapes:
                        p.fillPath(path, colour(color))
            for k, color, pen, path in shapes:
                self.strokes[k] = (color, pen, path)
        elif msg[0] == 4:
            self.bg = msg[2]
            self.cache = None

    def tile(self, key):
        zoom, left, top, width, height, h, col, lines, pattern, index = key
        image = QImage(width, height, QImage.Format.Format_ARGB32_Premultiplied)
        image.fill(colour(col))
        with QPainter(image) as p:
            if self.pdf is not None and 0 <= index < len(self.pdf):
                p.fillRect(image.rect(), Qt.GlobalColor.white)
                p.drawImage(
                    0, 0, pdf_tile(self.pdf, index, zoom, left, top, width, height)
                )
            p.translate(-left, -top)
            p.scale(zoom, zoom)
            p.setRenderHint(QPainter.RenderHint.Antialiasing)
            if self.bg is not None:
                p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform)
                p.drawImage(QRectF(0, 0, 1000, h), self.bg)
            elif pattern and index < 0:
                p.setPen(line(lines, 0.75))
                if pattern == 1:
                    for y in range(120, int(h - 40), 38):
                        p.drawLine(60, y, 940, y)
                elif pattern == 2:
                    for x in range(24, 1000, 24):
                        p.drawLine(QPointF(x, 0), QPointF(x, h))
                    for y in range(24, int(h), 24):
                        p.drawLine(0, y, 1000, y)
                elif pattern == 3:
                    p.setPen(line(lines, 2))
                    for y in range(24, int(h), 24):
                        for x in range(24, 1000, 24):
                            p.drawPoint(x, y)
            for highlight in (True, False):
                for color, pen, path in self.strokes.values():
                    if (pen == 3) == highlight:
                        p.fillPath(path, colour(color))
        return image

    def paint(self, p, origin, scale, viewport, props):
        x, y = origin
        w, h = viewport
        dpr = p.device().devicePixelRatioF()
        zoom = scale * dpr
        left = max(0, math.floor(-x * dpr))
        top = max(0, math.floor(-y * dpr))
        right = math.ceil(min((w - x) * dpr, 1000 * zoom))
        bottom = math.ceil(min((h - y) * dpr, props[0] * zoom))
        if left >= right or top >= bottom:
            return
        if (right - left) * (bottom - top) > 45000000:
            raise ValueError("display dimensions")
        key = (zoom, left, top, right - left, bottom - top, *props)
        if self.cache is None or self.cache[0] != key:
            self.cache = (key, self.tile(key))
        p.save()
        p.translate(x, y)
        p.scale(scale, scale)
        p.setClipRect(QRectF(0, 0, 1000, props[0]), Qt.ClipOperation.IntersectClip)
        p.drawImage(
            QRectF(
                left / zoom, top / zoom, (right - left) / zoom, (bottom - top) / zoom
            ),
            self.cache[1],
        )
        clip = p.clipBoundingRect()
        for color, size, pen, points in self.temp.values():
            if not points:
                continue
            prev = QPointF(*points[0][:2])
            if pen == 3:
                path = QPainterPath(prev)
                for a, b, _ in points:
                    path.lineTo(a, b)
                p.strokePath(path, line(color, size))
                continue
            bounds = clip.adjusted(-size, -size, size, size)
            for a, b, pressure in points:
                current = QPointF(a, b)
                if (
                    bounds.contains(current)
                    or bounds.contains(prev)
                    or bounds.intersects(QRectF(prev, current).normalized())
                ):
                    pressure = max(0, min(1, pressure))
                    p.setPen(
                        line(
                            color,
                            max(0.2, size * (0.34 + 1.11 * (1 - (1 - pressure) ** 2))),
                        )
                    )
                    if prev == current:
                        p.drawPoint(current)
                    else:
                        p.drawLine(prev, current)
                prev = current
        p.restore()


class Document:
    def __init__(self):
        self.pages = {}
        self.view = (1, 1, [])
        self.pdf = None
        self.cursor = None

    def load(self, path):
        self.pdf = pdfium.PdfDocument(str(path))
        for page in self.pages.values():
            page.pdf = self.pdf
            page.cache = None

    def apply(self, msg):
        if msg[0] == 1:
            self.view = msg[1:]
            self.pages = {v[0]: self.pages.get(v[0]) or Page() for v in self.view[2]}
            for item in self.view[2]:
                page = self.pages[item[0]]
                page.idx = item[-1]
                page.pdf = self.pdf
        elif msg[0] == 7:
            self.cursor = msg[1]
        elif msg[1] in self.pages:
            self.pages[msg[1]].change(msg)

    def transform(self, w, h):
        vw, vh, pages = self.view
        scale = min(w / vw, h / vh)
        extra = w - vw * scale
        left = extra * 0.5
        if pages and extra > 0:
            _, x, _, zoom, *_ = pages[0]
            # Use available paper on the other side when a horizontal edge is reached.
            lo = max(0.0, w - (x + 1000 * zoom) * scale)
            hi = min(extra, -x * scale)
            if lo <= hi:
                left = max(lo, min(hi, left))
            else:
                left = max(0, min(extra, w * 0.5 - (x + 500 * zoom) * scale))
        return scale, left, (h - vh * scale) * 0.5

    def cursor_damage(self, p, w, h):
        if not p:
            return None
        kind, x, y, r, d, color = p
        scale, ox, oy = self.transform(w, h)
        x = ox + x * scale
        y = oy + y * scale
        pad = math.ceil((r + 4 * d) * scale + 5)
        return (int(x) - pad, int(y) - pad, 2 * pad + 2, 2 * pad + 2)

    def damage(self, msg, w, h):
        # Live packets normally affect only the latest segment of one stroke.
        _, page, k, action, _, size, _, points = msg
        if not points or action == 3 or page not in self.pages:
            return None
        vw, vh, visible = self.view
        ratio, ox, oy = self.transform(w, h)
        for key, x, y, s, *_ in visible:
            if key != page:
                continue
            prev = self.pages[page].temp.get(k)
            span = points + (prev[3][-1:] if prev else [])
            xs = [ox + (x + s * a) * ratio for a, b, p in span]
            ys = [oy + (y + s * b) * ratio for a, b, p in span]
            pad = 4 + max(1, size * s * ratio)
            left = max(0, math.floor(min(xs) - pad))
            top = max(0, math.floor(min(ys) - pad))
            right = min(w, math.ceil(max(xs) + pad))
            bottom = min(h, math.ceil(max(ys) + pad))
            return (left, top, max(0, right - left), max(0, bottom - top))
        return None

    def draw(self, p, w, h):
        if min(w, h) <= 0:
            return
        ratio, ox, oy = self.transform(w, h)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        p.setClipRect(
            QRectF(0, oy, w, self.view[1] * ratio), Qt.ClipOperation.IntersectClip
        )
        for key, x, y, s, *props in self.view[2]:
            self.pages[key].paint(
                p, (ox + ratio * x, oy + ratio * y), s * ratio, (w, h), props
            )
        if self.cursor:
            kind, x, y, r, d, color = self.cursor
            p.translate(ox, oy)
            p.scale(ratio, ratio)
            pos = QPointF(x, y)
            p.setPen(line(color, max(1 / ratio, 1.5 * d)))
            if kind == 1:
                radius = max(r, 1.8 / ratio)
                p.setBrush(colour(color))
                p.setPen(line(0xAAFFFFFF, max(d, 1 / ratio)))
                p.drawEllipse(pos, radius, radius)
            elif kind == 3:
                p.drawLine(QPointF(x, y - r), QPointF(x, y + r))
                for yy in (y - r, y + r):
                    p.drawLine(QPointF(x - 3 * d, yy), QPointF(x + 3 * d, yy))
            else:
                p.drawEllipse(pos, r, r)

    def close(self):
        if self.pdf is not None:
            self.pdf.close()
            self.pdf = None


class Canvas(QWidget):
    def __init__(self):
        super().__init__()
        self.setAttribute(Qt.WidgetAttribute.WA_OpaquePaintEvent)
        self.reset()

    def reset(self):
        if hasattr(self, "doc"):
            self.doc.close()
        self.doc = Document()
        self.error = ""
        self.update()

    def receive(self, msg):
        regions = []
        if msg[0] == 2:
            regions = [self.doc.damage(msg, self.width(), self.height())]
        elif msg[0] == 7:
            regions = [
                self.doc.cursor_damage(c, self.width(), self.height())
                for c in (self.doc.cursor, msg[1])
            ]
        self.doc.apply(msg)
        if not any(regions):
            self.update()
        for rect in regions:
            if rect:
                self.update(*rect)

    def paintEvent(self, event):
        with QPainter(self) as p:
            p.fillRect(self.rect(), QColor("#222936"))
            if not self.error:
                p.setClipRegion(event.region())
                try:
                    self.doc.draw(p, self.width(), self.height())
                except (ValueError, RuntimeError, IndexError, pdfium.PdfiumError):
                    self.error = "页面无法显示，请在平板上检查文档并重新连接。"
                    self.update()
            else:
                p.setPen(Qt.GlobalColor.white)
                p.drawText(self.rect(), Qt.AlignmentFlag.AlignCenter, self.error)
