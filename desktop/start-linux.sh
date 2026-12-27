#!/bin/sh
set -eu
cd "$(dirname "$0")"
envdir=.venv-0.1.0
if [ ! -f "$envdir/ready" ]; then
    echo "正在准备接收端。首次运行需联网下载依赖。"
    python3 -c 'import sys; sys.exit(0 if (3, 11) <= sys.version_info[:2] <= (3, 13) else "请安装 Python 3.11 至 3.13。")'
    python3 -m venv "$envdir"
    "$envdir/bin/python" -m pip install --only-binary=:all: -r requirements.txt
    touch "$envdir/ready"
fi
exec "$envdir/bin/python" main.py
