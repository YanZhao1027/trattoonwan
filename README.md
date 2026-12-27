# trattoonwan

在安卓平板上写笔记，电脑同步显示当前文档、笔迹和悬停笔尖。平板负责书写，Windows 或 Ubuntu 电脑按显示器分辨率绘制页面。两端界面默认简体中文。

[下载安卓 APK](https://github.com/YanZhao1027/trattoonwan/releases/download/v0.1.0/trattoonwan-0.1.0-android.apk) · [下载 Windows / Linux 接收端](https://github.com/YanZhao1027/trattoonwan/releases/download/v0.1.0/trattoonwan-0.1.0-desktop.zip) · [更新记录和校验值](https://github.com/YanZhao1027/trattoonwan/releases)

## 第一次连接

1. **安装平板端**。在 Android 15 或更高版本的平板上安装 APK，打开一条笔记或导入 PDF。悬停需要平板和手写笔能提供悬停事件。
2. **启动电脑端**。完整解压接收端压缩包。在 Windows 10/11 x64 上双击 `desktop/start-windows.cmd`。在 Ubuntu 上进入解压后的目录，运行 `sh desktop/start-linux.sh`。首次启动需联网下载依赖，安装后可离线投影。
3. **连接局域网**。在电脑上选择平板可以访问的 IPv4 地址，点击「开始接收」。若打开热点后没有出现新地址，点击「刷新」。
4. **核对两台设备**。轻点平板笔记顶部的「投影」，输入电脑显示的地址和六位配对码。点击「核对指纹」，逐组检查两端的四组字符，完全相同再确认。配对时请避免向旁人展示配对码。
5. **开始书写**。电脑按 F11 全屏，Esc 退出全屏。平板点击「停止」、离开笔记或切到后台都会结束这次投影。电脑端「停止接收」会关闭监听。

![电脑接收端的中文配对界面，地址、配对码和指纹均为示例](docs/receiver.png)

图中各项均为示例。请以自己电脑上当次显示的内容为准。

## 热点与有线网络

| 使用场景 | 操作 |
| --- | --- |
| Windows 电脑开热点 | 在「设置 → 网络和 Internet → 移动热点」中开启 Wi-Fi 共享。平板加入该热点，电脑选择热点网卡的地址。 |
| 电脑接有线网，平板接 Wi-Fi | 两端接入同一路由器，电脑选择以太网地址。两端应在同一 IPv4 子网，路由器需允许有线与无线设备互访。 |
| 两端连接手机热点 | 选择电脑的 Wi-Fi 地址。如果热点隔离了客户端，可改由电脑开热点。 |

只需一条可互访的本地网络。接收端仅在选定的本地地址上监听 TCP 35733，一次接收一台平板。请使用可信网络。如果防火墙询问是否允许连接，按需仅允许可信的本地网络。无需关闭防火墙、设置公网端口转发或安装 ADB。

## 画面与文件

- **等高宽屏**。平板横向可见范围居中，电脑利用多出的宽度展示左右页面。接近纸张边缘时优先补足另一侧。纸张本身没有更多内容时保留边距。窄窗口会完整容纳平板视野。公开演示前请检查页面左右两侧的内容。
- **实时笔迹**。书写时发送笔尖坐标和压力，抬笔后用平板生成的矢量轮廓替换临时笔画。缩放和移动后按电脑实际像素重新绘制。橡皮擦、撤销、悬停点与页面使用同一坐标映射。
- **本地 PDF**。首次投影会把完整原件保存到电脑用户主目录下的 `TrattoOnWAN/PDF`。点击「PDF 文件夹」即可打开。文件通过 SHA-256 校验，相同内容再次投影命中缓存时无需重传。电脑上的 PDF 在断开后仍会保留，可按需手动删除。
- **笔记留在平板**。电脑不录屏，投影不包含 Android 桌面、通知或其他应用。插图和文本框变化时会同步对应页面的图层。电脑不将笔迹写回 PDF，需要带批注的文件时，请在平板上导出 PDF。
- **延迟**。状态栏显示最近一段时间的网络往返中位数。实际笔尖到屏幕的延迟还受采样、系统合成和刷新率影响。60 Hz 每帧约 16.7 ms，项目不承诺 10 ms 内显示。

## 安装说明与常见问题

**从旧版迁移**。公开版包名为 `io.github.yanzhao1027.trattoonwan`，独立签名，与原版 Tratto 和早期定制版分开存储。请先在旧应用里导出完整的 `.tratto` 备份，再在新应用「设置 → 备份 → 从文件恢复」中选择「合并」。核对笔记后保留一份原始备份。新协议需使用同一发布版本的平板端和电脑端。

**电脑端启动失败**。Windows 启动器下载独立的 Python 3.12.10 和经过校验的依赖，存放在解压目录的 `.runtime-win-0.1.0`。请解压到可写目录，确保首次运行能访问 python.org 和 files.pythonhosted.org。Ubuntu 需 Python 3.11–3.13、venv 和图形桌面。Ubuntu 24.04 如缺依赖可以安装 `python3-venv libxcb-cursor0 libxkbcommon-x11-0 libgl1`。已有 Python 的用户也可按[开发指南](docs/development.md)手动运行。

**看不到电脑或指纹不一致**。取消连接，确认平板仍连着该 Wi-Fi，电脑没有选中 VPN 或虚拟机网卡。检查两端时间，重新开始接收。不同子网或启用终端隔离的校园网可能阻止直连。

**兼容性范围**。v0.1.0 的发布 APK 采用上游 Libera 构建，支持本地文件夹备份。该版本不含 Google Drive、Docs、ML Kit 手写识别和自动计算。中文界面与手写文字识别是两项独立功能。Windows x64 运行库已在 Wine 下做兼容性测试，原生 Windows 热点与不同品牌笔的表现仍需实机验证。

## 源码与许可

[构建、测试与协议说明](docs/development.md) · [MIT 许可证](LICENSE)

基于 Andrea Brescia 的 [Tratto v1.2.0](https://github.com/Frumorn12/tratto/tree/e6380275890aa43c9fdf9f9bef66cb0756c54c04) 独立开发。保留上游版权声明，新增代码同样采用 MIT 许可证。本项目与上游分别维护。

感谢 Jetpack Compose、Jetpack Ink、PdfBox-Android 和 Material Symbols。相关声明见 [Android 许可目录](app/src/main/assets/licenses)。[Manrope](docs/OFL-Manrope.txt)、[Liberation](docs/OFL-Liberation.txt) 和 [Hershey 字体](docs/Hershey-fonts.txt) 遵循各自的授权条款。接收端使用 PySide6 Essentials、pypdfium2 和 cryptography，依赖项各自的许可随其发行包提供。
