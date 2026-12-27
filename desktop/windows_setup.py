"""Populate the private Windows runtime with the exact wheels in the lock file."""

import hashlib
import shutil
import sys
import tempfile
from pathlib import Path
from urllib.request import urlopen
from zipfile import ZipFile

BASE = Path(__file__).resolve().parent
RUNTIME = BASE / ".runtime-win-0.1.0"


def install():
    if Path(sys.executable).resolve().parent != RUNTIME:
        raise SystemExit("请使用 start-windows.cmd 启动。")
    lock = (BASE / "windows-x64.lock").read_text(encoding="ascii")
    for line in lock.splitlines():
        digest, url = line.split()
        if not url.startswith("https://files.pythonhosted.org/"):
            raise ValueError("依赖下载地址无效")
        print("正在安装", url.rsplit("/", 1)[-1], flush=True)
        with tempfile.TemporaryFile() as wheel:
            with urlopen(url, timeout=90) as response:
                shutil.copyfileobj(response, wheel)
            wheel.seek(0)
            if hashlib.file_digest(wheel, "sha256").hexdigest() != digest:
                raise ValueError("文件校验失败，请重新下载")
            with ZipFile(wheel) as archive:
                archive.extractall(RUNTIME)
    (RUNTIME / "python312._pth").write_text(
        "python312.zip\n.\n..\nimport site\n", encoding="ascii"
    )
    (RUNTIME / "ready").write_text("0.1.0", encoding="ascii")


if __name__ == "__main__":
    install()
