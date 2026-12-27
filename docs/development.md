# 构建与验证

## 安卓端

在仓库根目录配置 JDK 21、Android SDK Platform 37 与 Build Tools 37.0.0。将 SDK 路径设为 ANDROID_HOME 或写入本地 local.properties。使用项目自带的 Gradle Wrapper。

```sh
./gradlew :app:assembleLiberaDebug
./gradlew :app:testLiberaDebugUnitTest :app:testCompletaDebugUnitTest
./gradlew :app:assembleLiberaRelease
```

最低 API 35，目标 API 36。默认 Libera 构建使用本地文件夹备份。保留上游可选的 Completa 源代码，其中的 Google 功能需要单独配置，手写识别模型仍为意大利语。两种构建使用同一应用 ID。首次试用可安装 debug 构建。release 默认不签名，需要使用自己的签名。不要提交密钥、口令或包含凭据的配置文件。

## 桌面端

建议使用 Python 3.12 x64。在仓库根目录运行以下命令。Windows 下把 `.venv/bin/python` 换为 `.venv\Scripts\python.exe`，创建环境时可用 `py -3.12`。

```sh
python3 -m venv .venv
.venv/bin/python -m pip install --only-binary=:all: -r desktop/requirements.txt
.venv/bin/python desktop/main.py
.venv/bin/python -m unittest discover -s desktop -p 'test_*.py' -v
```

测试会使用 Qt 无窗口模式，网络用例只连接回环地址。设置 TOW_TEST_PYTHON 为上述 Python 可执行文件的绝对路径，可启用 Kotlin 与桌面端的 TLS 联测。未设置时只跳过该联测。若之前已执行过同名任务，使用 `--rerun-tasks`。

```sh
TOW_TEST_PYTHON="$PWD/.venv/bin/python" ./gradlew :app:testLiberaDebugUnitTest --tests '*PeerTransportTest' --rerun-tasks
```

桌面 ZIP 中的 Windows 启动器会在首次运行时下载独立 Python 以及 windows-x64.lock 指定的六个 wheel，按 SHA-256 校验并在应用目录下解压。解压目录可整体移除，另存的 PDF 需自行清理。启动器不改 PATH，不创建系统服务。

## 连接与消息

1. 桌面手动选取网卡，按接口的实际子网前缀限制连接。每次开始接收时创建临时证书，先向平板发送带长度前缀的 DER 证书。
2. 平板检查证书，显示 SHA-256 的前 8 个字节供两端核对。确认后以该证书为信任锚建立 TLS 1.3 连接，并再次比较实际对端证书。核对或握手失败时，平板不会发送配对码或文档。
3. 平板在 TLS 内发送 ASCII 编码的 `TOW01` 加六位配对码。接收端返回 `OK` 后开始同步。结束会话或连续五次配对失败后更换配对码。发现指纹不同应立即取消。
4. 每帧前四字节为大端无符号长度。握手后消息的首字节表示类型。短帧最多 64 KiB，类型 8 分片重组上限为 24 MiB，单个 PDF 原件上限为 4 GiB。平板发送队列优先调度实时笔尖和视口消息。

| 类型 | 内容 |
| --- | --- |
| 1 | 平板绘图区尺寸、可见页位置、缩放、纸张样式和 PDF 页码 |
| 2 | 临时笔画 ID、起落笔状态、压力采样点与笔刷 |
| 3 | 新增或删除的矢量笔画，以及需要替换的临时笔画 ID |
| 4、12 | 插图与文本等页面背景层，分别使用 JPEG 和透明 PNG |
| 5、6 | 往返计时回显和统计值 |
| 7 | 笔尖、橡皮擦、文本和套索悬停指示 |
| 8 | 带末片标记的大消息分片 |
| 9、10、11 | PDF 元数据与应答、文件块、完成校验 |

页面宽度使用 1000 个逻辑单位。先用平板给出的缩放和平移将页面坐标变成平板坐标。接收端再用同一个等比变换映射到窗口。宽屏以两端绘图区高度比作为缩放，额外宽度优先左右均分，在页面边界处调整偏移。悬停本身已经是平板坐标，仅应用第二次变换。放大时 PDFium 只栅格化窗口可见区域。落笔期间合并局部刷新，收到新笔画的最终轮廓后按当前像素密度绘制。

## 发布前检查

- 在空白页写字，停笔后放大，验证轮廓、撤销、橡皮擦和悬停消失。
- 将宽 PDF 放大，检查左右边缘和正中位置。重复连接同一文档，确认第二次复用本地原件。
- 在可信热点下用实际平板与电脑互连，检查切换应用和停止接收后画面清空。对照不同刷新率时分别记录网络往返与视觉延迟。
- 仅发布 APK、接收端源码压缩包和校验文件。桌面运行时、私钥、笔记、PDF、设备日志和本地配置应排除。
