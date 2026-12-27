"""Launch with python main.py or the platform launcher."""

import ipaddress
import sys
import threading

import pypdfium2 as pdfium
from protocol import PDF_ROOT, PORT, Listener, local
from PySide6.QtCore import QLocale, Qt, QUrl, Signal, Slot
from PySide6.QtGui import QDesktopServices, QKeySequence, QShortcut
from PySide6.QtNetwork import QNetworkInterface
from PySide6.QtWidgets import (
    QApplication,
    QComboBox,
    QFrame,
    QHBoxLayout,
    QLabel,
    QMainWindow,
    QPushButton,
    QStackedWidget,
    QVBoxLayout,
    QWidget,
)
from viewer import Canvas

STYLE = """
QMainWindow, #root { background: #f3f5f8; }
QWidget { color: #172437; font-size: 15px; }
#bar { background: #fff; border-bottom: 1px solid #dfe5ec; }
QLabel#brand { font-size: 21px; font-weight: 700; color: #146352; }
QLabel#title { font-size: 25px; font-weight: 700; }
QLabel#muted { color: #52647a; font-size: 14px; }
QLabel#pin { font-size: 48px; font-weight: 700; letter-spacing: 5px; color: #116653; }
QLabel#finger { font-size: 21px; font-weight: 600; letter-spacing: 1px; }
QFrame#card { background: white; border: 1px solid #dfe5ec; border-radius: 18px; }
QPushButton, QComboBox { padding: 9px 14px; border-radius: 7px; border: 1px solid #c9d4df; background: #fff; }
QPushButton:hover, QComboBox:hover {background: #ebf5f2; border-color: #569e8f;}
QPushButton#primary {color: white; background: #126653; border-color: #126653; font-weight: 600;}
QPushButton#primary:hover {background: #0a5140;}
QPushButton#primary:disabled {background: #e6ebf0; border-color: #e6ebf0; color: #5b697a;}
QPushButton:disabled,QComboBox:disabled {background: #e6ebf0; color: #5b697a;}
QComboBox QAbstractItemView {background: white; selection-background-color: #126653;}
"""


def interfaces():
    result = {}
    flags = QNetworkInterface.InterfaceFlag
    for nic in QNetworkInterface.allInterfaces():
        if (
            not (nic.flags() & flags.IsUp and nic.flags() & flags.IsRunning)
            or nic.flags() & flags.IsLoopBack
        ):
            continue
        for entry in nic.addressEntries():
            ip = entry.ip().toString()
            if "." not in ip or ":" in ip or entry.prefixLength() <= 0:
                continue
            addr = ipaddress.ip_interface(f"{ip}/{entry.prefixLength()}")
            if not local(addr.ip):
                continue
            name = nic.humanReadableName()
            virtual = name.lower().startswith(
                ("docker", "veth", "br-", "virbr", "vmnet", "vbox", "vethernet")
            )
            result[ip] = (
                ip != "192.168.137.1",
                virtual,
                addr.ip.is_link_local,
                ip,
                name,
                addr,
            )
    return [
        (f"{ip}    ·    {name}", addr)
        for _, _, _, ip, name, addr in sorted(result.values())
    ]


def label(text, name="muted"):
    item = QLabel(text)
    item.setObjectName(name)
    return item


def button(text, action):
    item = QPushButton(text)
    item.clicked.connect(action)
    return item


class Window(QMainWindow):
    packet = Signal(int, object)

    def __init__(self):
        super().__init__()
        self.setWindowTitle("trattoonwan  ·  笔记投影")
        self.resize(1100, 760)
        self.server = None
        self.generation = 0
        self.packet.connect(self.handle, Qt.ConnectionType.QueuedConnection)
        root = QWidget()
        root.setObjectName("root")
        self.setCentralWidget(root)
        layout = QVBoxLayout(root)
        layout.setContentsMargins(0, 0, 0, 0)
        layout.setSpacing(0)
        self.bar = QWidget()
        self.bar.setObjectName("bar")
        row = QHBoxLayout(self.bar)
        row.setContentsMargins(22, 12, 22, 12)
        row.addWidget(label("trattoonwan", "brand"))
        self.info = label("")
        self.rtt = label("")
        self.full = button("全屏  F11", self.toggle)
        self.full.setEnabled(False)
        row.addSpacing(10)
        row.addWidget(self.info)
        row.addStretch()
        row.addWidget(self.rtt)
        row.addWidget(button("PDF 文件夹", self.open_folder))
        row.addWidget(self.full)
        self.stopbutton = button("停止接收", self.stop)
        row.addWidget(self.stopbutton)
        layout.addWidget(self.bar)
        self.stack = QStackedWidget()
        layout.addWidget(self.stack, 1)
        landing = QWidget()
        self.stack.addWidget(landing)
        self.canvas = Canvas()
        self.stack.addWidget(self.canvas)
        box = QVBoxLayout(landing)
        card = QFrame()
        card.setObjectName("card")
        card.setMinimumWidth(595)
        box.addWidget(card, 0, Qt.AlignmentFlag.AlignCenter)
        body = QVBoxLayout(card)
        body.setSpacing(13)
        body.setContentsMargins(34, 28, 34, 28)
        body.addWidget(label("连接平板", "title"))
        body.addWidget(label("电脑与平板接入同一局域网，或让平板加入电脑的移动热点。"))
        body.addSpacing(4)
        body.addWidget(label("电脑 IPv4 地址"))
        select = QHBoxLayout()
        self.nics = QComboBox()
        self.nics.setMinimumWidth(340)
        self.refreshbutton = button("刷新", self.refresh)
        self.startbutton = button("开始接收", self.start)
        self.startbutton.setObjectName("primary")
        select.addWidget(self.nics, 1)
        select.addWidget(self.refreshbutton)
        select.addWidget(self.startbutton)
        body.addLayout(select)
        body.addSpacing(6)
        body.addWidget(label("在平板笔记内轻点“投影”，输入上方地址和六位配对码。"))
        self.pin = label("—", "pin")
        body.addWidget(self.pin)
        body.addWidget(label("确认两端指纹完全一致后，再开始投影。"))
        self.fingerprint = label("—", "finger")
        body.addWidget(self.fingerprint)
        body.addSpacing(8)
        note = label("仅连接可信设备。PDF 原件保留在本机，手写批注只在投影时显示。")
        note.setWordWrap(True)
        body.addWidget(note)
        self.shortcuts = []
        for key, action in (("F11", self.toggle), ("Escape", self.leave)):
            s = QShortcut(QKeySequence(key), self)
            s.activated.connect(action)
            self.shortcuts.append(s)
        self.controls(False)
        self.refresh()

    def refresh(self):
        old = self.nics.currentData()
        self.nics.clear()
        for desc, iface in interfaces():
            self.nics.addItem(desc, iface)
        for i in range(self.nics.count()):
            if old == self.nics.itemData(i):
                self.nics.setCurrentIndex(i)
        self.startbutton.setEnabled(self.nics.count() > 0)
        self.info.setText(
            "请选择平板能访问的网卡"
            if self.nics.count()
            else "请先打开热点或连接局域网，再点击刷新"
        )

    def controls(self, on):
        for widget in (self.nics, self.refreshbutton, self.startbutton):
            widget.setEnabled(not on)
        self.stopbutton.setVisible(on)

    def start(self):
        addr = self.nics.currentData()
        if not addr or self.server:
            return
        self.generation += 1
        gen = self.generation
        try:
            self.server = Listener(addr, lambda msg: self.packet.emit(gen, msg))
        except (OSError, ValueError):
            self.info.setText(f"无法监听，请刷新网卡并检查端口 {PORT} 是否被占用")
            return
        self.controls(True)
        self.pin.setText(self.server.pin)
        self.fingerprint.setText(self.server.fingerprint)
        self.info.setText(f"正在等待平板   ·   {addr.ip}")
        self.thread = threading.Thread(target=self.server.loop, daemon=True)
        self.thread.start()

    @Slot(int, object)
    def handle(self, gen, msg):
        if gen != self.generation:
            return
        t = msg[0]
        if t == "connected":
            self.info.setText("已连接")
            self.stack.setCurrentWidget(self.canvas)
            self.full.setEnabled(True)
        elif t == "closed":
            self.idle()
            self.pin.setText(msg[1])
            self.info.setText("等待连接   ·   配对码已更新")
        elif t == "progress":
            self.info.setText(f"正在保存 PDF   {msg[1]}%")
        elif t == "pdf":
            try:
                self.canvas.doc.load(msg[1])
                self.info.setText("已打开本地 PDF" if msg[2] else "PDF 原件已保存")
                self.canvas.update()
            except (OSError, ValueError, RuntimeError, pdfium.PdfiumError):
                self.info.setText("PDF 无法打开，请检查文件或密码")
        elif t == 6:
            self.rtt.setText(f"网络往返中位数 {msg[1]:.1f} ms")
        else:
            self.canvas.receive(msg)

    def idle(self):
        self.leave()
        self.stack.setCurrentIndex(0)
        self.full.setEnabled(False)
        self.rtt.clear()
        self.canvas.reset()

    def stop(self):
        self.generation += 1
        if self.server:
            self.server.stop()
            self.server = None
        self.idle()
        self.controls(False)
        self.pin.setText("—")
        self.fingerprint.setText("—")
        self.info.setText("已停止接收")

    def toggle(self):
        if self.isFullScreen():
            self.leave()
        elif self.stack.currentIndex() == 1:
            self.maximized = self.isMaximized()
            self.bar.hide()
            self.showFullScreen()

    def leave(self):
        if self.isFullScreen():
            self.bar.show()
            if self.maximized:
                self.showMaximized()
            else:
                self.showNormal()

    def open_folder(self):
        try:
            PDF_ROOT.mkdir(parents=True, mode=0o700, exist_ok=True)
            if QDesktopServices.openUrl(QUrl.fromLocalFile(str(PDF_ROOT))):
                return
        except OSError:
            pass
        self.info.setText("无法打开 PDF 文件夹，请检查权限")

    def closeEvent(self, event):
        self.stop()
        super().closeEvent(event)


if __name__ == "__main__":
    QLocale.setDefault(QLocale("zh_CN"))
    app = QApplication(sys.argv)
    app.setStyle("Fusion")
    app.setStyleSheet(STYLE)
    window = Window()
    window.show()
    sys.exit(app.exec())
