# 行车记录仪（dvr-panel）

两个部分：

1. **Web 预览端**（根目录 `main.go`、`dvr.html`）：本地记录仪面板（端口 8090），包含实时画面、文件列表和设置页面。
2. **车机原生 HMI 插件**（`agent/src/dvr/`）：通过 Java agent 注入 HMI JVM，在应用网格中注册「行车记录仪」原生页面，负责连接记录仪热点、实时流预览、文件回放、照片和设置。

> VW HUB 原生页面已经拆分到独立项目 **vw-id-vwhub**（`native-agent/`）；本仓库只保留行车记录仪，不再依赖 VW HUB 页面代码。
> VW HUB 的网页版控制台是独立项目 **vw-id-lamp-panel**。

使用前请先阅读 [DISCLAIMER.md](DISCLAIMER.md)。**本仓库不包含原厂 `hmi.jar`、`osgi.jar`、固件或车辆私有数据，部署需要自己在车机上完成并自行承担风险。**

## 需要自己填写的占位符

- `DDPAI_MINI3S_XXXX`：替换成你的记录仪热点 SSID（在 `agent/src/dvr/DvrClient.java`、`DvrPage.java`、`main.go` 和 `config.example.json` 中搜索）
- `CHANGE_ME`：替换成你的记录仪热点密码（在 `agent/src/dvr/DvrClient.java` 和 `config.example.json` 中搜索）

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

## 目录

- `main.go`、`dvr.html`：Web 端服务与页面
- `agent/src/dvr/`：行车记录仪原生 HMI 插件源码
- `agent/make-plugin-car.ps1`：插件图片生成脚本（运行前先把 `car-photo-wide-s.jpg` 放到 `agent/`）
- `deploy/`：车机侧启动/注入脚本示例
- `ref/ddpai-protocol.md`：记录仪 HTTP/TCP 接口调研记录