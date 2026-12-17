# 行车记录仪（dvr-panel）

两个部分：

1. **Web 预览端**（根目录 `main.go`、`dvr.html`）：本地记录仪面板（端口 8090），包含实时画面、文件列表和设置页面。
2. **车机原生 HMI 插件**（`agent/src/dvr/`）：通过 Java agent 注入 HMI JVM，在应用网格中注册「行车记录仪」原生页面，负责连接记录仪热点、实时流预览、文件回放、照片和设置。

> VW HUB 原生页面已经拆分到独立项目 **vw-id-vwhub**（`native-agent/`）；本仓库只保留行车记录仪，不再依赖 VW HUB 页面代码。
> VW HUB 的网页版控制台是独立项目 **vw-id-lamp-panel**。

使用前请先阅读 [DISCLAIMER.md](DISCLAIMER.md)。**本仓库不包含原厂 `hmi.jar`、`osgi.jar`、固件或车辆私有数据，部署需要自己在车机上完成并自行承担风险。**

## 需要自己填写的占位符

- `DDPAI_MINI3S_XXXX`：替换成你的记录仪热点 SSID（在 `agent/src/dvr/DdpaiClient.java`、`main.go` 和 `config.example.json` 中搜索；页面通过适配器 `ssidText()` 获取）
- `CHANGE_ME`：替换成你的记录仪热点密码（在 `agent/src/dvr/DdpaiClient.java` 和 `config.example.json` 中搜索）

> 原生 HMI 插件也支持安装时配置：把 `ssid=你的热点`、`pass=你的密码` 写入车机 `/data/dvr-panel-agent/dvr.conf`（每行一项，权限建议 600），`DdpaiClient` 启动时会优先读取该文件，无需重新编译 JAR。`deploy/install.sh` 的 `--ssid` / `--pass` 参数会自动生成该文件。

配置文件示例见 `config.example.json`，实际部署时复制为 `config.json` 并修改；不要把真实密码提交回 Git。

## 编译

### Go Web 端

```powershell
go build -o dvr-panel-win.exe .
$env:GOOS = 'linux'; $env:GOARCH = 'arm64'; $env:CGO_ENABLED = '0'
go build -trimpath -ldflags '-s -w' -o dvr-panel-arm64 .
```

### HMI Java Agent

需要自行准备对应车机版本的 `hmi.jar` 和 `osgi.jar`（放到自己的本地目录并通过 `-cp` 指定，不要提交到仓库）：

```powershell
javac --release 8 -encoding UTF-8 -cp "hmi.jar;osgi.jar" -d agent/build/classes agent/src/dvr/*.java
jar cfm agent/dvr-agent.jar agent/MANIFEST.MF -C agent/build/classes .
```

`agent/MANIFEST.MF` 已声明 `Premain-Class` / `Agent-Class`，用于挂载到 HMI 进程。部署脚本见 `deploy/`，通常需要把包、`dvr.png` 放到车机 `/data/dvr-panel-agent/` 并通过开机脚本或服务注入；注入后 HMI 重启才会加载新包。具体目录和重启方式请按自己的车机调整。

### 车机原生安装脚本

编译出 `dvr-agent.jar` 后，把 `deploy/install.sh`、`deploy/boot.sh`、`deploy/run.sh`、`deploy/manifest`、`deploy/attach-loader.jar`、`deploy/dvr.png` 和 `dvr-agent.jar` 放到同一目录，在车机上用 root 执行：

```sh
sh install.sh --ssid "你的记录仪热点" --pass "你的热点密码"
# 或者先只装文件，之后再写 /data/dvr-panel-agent/dvr.conf
sh install.sh
```

脚本会备份旧文件，把插件安装到 `/data/dvr-panel-agent/`，并注册 `/data/vwhub/plugins/80-dvr-panel/{manifest,run.sh}`。重启车机后生效，或执行 `/bin/sh /data/dvr-panel-agent/boot.sh &` 立即注入。`--start` 可在安装后自动后台执行一次注入器。

也可以只上传单文件 `deploy/install-dvr-native.sh` 到车机（已内置当前 `dvr-agent.jar`、`attach-loader.jar`、图标和启动脚本），直接执行：

```sh
sh install-dvr-native.sh --ssid "你的记录仪热点" --pass "你的热点密码"
```

## 通用适配器与设置 schema

原生 HMI 页面只依赖 `agent/src/dvr/DvrAdapter.java`，不绑定具体品牌：

- `DvrAdapter`：定义连接/断开热点、设备信息、文件列表、实时流、回放、照片、拍照/紧急录像、删除和设置读写等通用能力；共享模型 `Info`、`Lists`、`Photo`、`LiveStream`、`FilePlayer`、`SettingsSchema` 也在接口内。
- `DdpaiClient`：盯盯拍 MINI3S 的当前参考实现（原 `DvrClient`）。品牌相关的 IP、热点连接脚本、CGI 路径、RTSP 流和 gstreamer 管线都集中在这里。
- `DvrPage`：通用原生界面。设置页不写死字段，而是按 `fetchSettings()` 返回的 `SettingsSchema` 动态渲染：
  - `toggle`：开关项，点击后在 `on/off` 间切换；
  - `choice`：单选项，点击弹出选项列表；
  - 每个 `SettingItem` 有 `key/label/type/value/options/hint`，显示值通过 `displayValue()` 映射；保存时调用 `saveSetting(key, value)`。

### 新增其他品牌（例如海康威视）

1. 新建 `XxxClient implements DvrAdapter`，按该品牌协议实现 `wifiConnect`、`fetchInfo`、`fetchLists`、`fetchSettings`、`saveSetting`、`createLiveStream`、`createFilePlayer`、`fetchPhoto`、`deleteEvent` 等方法。
2. 在 `fetchSettings()` 中把该品牌支持的设置项组装成 `SettingsSchema`（不支持或未知的项直接不返回，页面自动隐藏）。
3. 在 `saveSetting()` 中把通用 item key 映射到该品牌的实际接口字段和值类型。
4. 修改 `DvrAdapter.create()` 返回新实现即可，`DvrPage` 不需要改品牌逻辑。

> 不同品牌支持的设置项并不统一（录制声音、水印、分辨率、循环时长、灵敏度等只是概念通用），实际字段名、枚举值、接口和是否支持都要以对应适配器为准；多镜头、专属功能等扩展项可在自己的 schema 中增加。

## 目录

- `main.go`、`dvr.html`：Web 端服务与页面
- `agent/src/dvr/`：行车记录仪原生 HMI 插件源码
- `agent/make-plugin-car.ps1`：插件图片生成脚本（运行前先把 `car-photo-wide-s.jpg` 放到 `agent/`）
- `deploy/`：车机侧安装脚本 `install.sh`、单文件自包含版 `install-dvr-native.sh`、启动/注入脚本 `boot.sh`、`run.sh`、`manifest`、`attach-loader.jar` 和插件图标 `dvr.png`
- `ref/ddpai-protocol.md`：记录仪 HTTP/TCP 接口调研记录