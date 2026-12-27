@echo off
setlocal
chcp 65001 >nul
cd /d "%~dp0" || exit /b 1
title trattoonwan
set "RUNTIME=.runtime-win-0.1.0"
if exist "%RUNTIME%\ready" goto launch
echo 正在为当前文件夹准备 Windows x64 接收端。首次启动需联网下载约 90 MB。
if not exist "%RUNTIME%" mkdir "%RUNTIME%" || goto fail
curl.exe --fail --location --retry 2 --proto "=https" -o "%RUNTIME%\python.zip" "https://www.python.org/ftp/python/3.12.10/python-3.12.10-embed-amd64.zip" || goto fail
certutil.exe -hashfile "%RUNTIME%\python.zip" SHA256 | findstr.exe /i /c:"4acbed6dd1c744b0376e3b1cf57ce906f9dc9e95e68824584c8099a63025a3c3" >nul || goto fail
tar.exe -xf "%RUNTIME%\python.zip" -C "%RUNTIME%" || goto fail
"%RUNTIME%\python.exe" -X utf8 windows_setup.py || goto fail
:launch
"%RUNTIME%\python.exe" -X utf8 main.py || goto fail
exit /b 0
:fail
echo 启动失败。请确认已经完整解压、网络正常，并使用 Windows 10 或 11 的 64 位版本。
echo 如需手动安装，请按 README.md 中的步骤操作。
pause
exit /b 1
