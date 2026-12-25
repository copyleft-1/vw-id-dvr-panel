# 行车记录仪（dvr-panel）

车机原生 HMI 插件（`agent/src/dvr/`）：通过 Java Agent 注入 HMI JVM，在应用网格注册「行车记录仪」原生页面，支持连接记录仪热点、实时画面、录像文件列表与缩略图、视频回放、照片和设置。

采用车机原生应用设计风格，页面跟随车机主题强调色和日间/夜间模式自动配色，左侧栏底部提供关闭按钮。使用前请先阅读 [DISCLAIMER.md](DISCLAIMER.md)。

> 本仓库不包含原厂 `hmi.jar`、`osgi.jar`、固件或车辆私有数据。部署需要自行在车机上完成并承担风险。

## 效果示意图

| 实时画面（日间） | 实时画面（夜间） |
| --- | --- |
| ![实时画面·日间](docs/screenshots/dvr-live.png) | ![实时画面·夜间](docs/screenshots/dvr-live-night.png) |

| 回放（文件选择） | 设置 |
| --- | --- |
| ![回放·文件选择](docs/screenshots/dvr-playback.png) | ![设置](docs/screenshots/dvr-settings.png) |

## 功能概览

- **实时画面**：连接记录仪热点后自动拉取实时流，支持全屏预览。
- **回放 / 文件列表**：按普通录像、紧急录像、照片分类浏览，支持排序和翻页；缩略图在打开列表后后台异步加载并缓存，不阻塞连接。
- **回放播放器**：支持播放/暂停、上一段/下一段、全屏和照片查看。
- **设置**：按 `SettingsSchema` 动态渲染，支持开关项、选项项、存储卡信息和设备状态。
- **主题**：自动跟随车机日间/夜间模式和氛围灯强调色。

## 占位符与配置

源码中的记录仪热点信息需要自行替换：

- `DDPAI_MINI3S_XXXX`：记录仪热点 SSID
- `CHANGE_ME`：记录仪热点密码

也可以不重新编译，直接把配置写到车机 `/data/dvr-panel-agent/dvr.conf`（每行一项，权限建议 `600`）：

```ini
ssid=你的记录仪热点
pass=你的热点密码
```

`DdpaiClient` 启动时会优先读取该文件；`deploy/install.sh` 的 `--ssid` / `--pass` 参数会自动生成它。

## 编译

需要自行准备对应车机版本的 `hmi.jar` 和 `osgi.jar`（放在本地目录并通过 `-cp` 指定，不要提交到仓库）：

```powershell
javac --release 8 -encoding UTF-8 -cp "hmi.jar;osgi.jar" -d agent/build/classes agent/src/dvr/*.java
jar cfm agent/dvr-agent.jar agent/MANIFEST.MF -C agent/build/classes .
```

`agent/MANIFEST.MF` 已声明 `Premain-Class` / `Agent-Class`。仓库内的 `agent/dvr-agent.jar` 和 `deploy/dvr-agent.jar` 是当前源码构建的版本。

## 安装到车机

### 脚本安装

把 `deploy/install.sh`、`deploy/boot.sh`、`deploy/run.sh`、`deploy/manifest`、`deploy/attach-loader.jar`、`deploy/dvr.png` 和 `dvr-agent.jar` 放到车机同一目录，使用 root 执行：

```sh
sh install.sh --ssid "你的记录仪热点" --pass "你的热点密码"
# 或者只安装文件，之后再写 /data/dvr-panel-agent/dvr.conf
sh install.sh
```

脚本会备份旧文件，安装到 `/data/dvr-panel-agent/`，并注册 `/data/vwhub/plugins/80-dvr-panel/{manifest,run.sh}`。重启车机后生效，或执行 `/bin/sh /data/dvr-panel-agent/boot.sh &` 立即注入。

也可以只上传单文件 `deploy/install-dvr-native.sh`（已内置当前 `dvr-agent.jar`、`attach-loader.jar`、图标和启动脚本），直接执行：

```sh
sh install-dvr-native.sh --ssid "你的记录仪热点" --pass "你的热点密码"
```

## 目录结构

- `agent/src/dvr/`：原生 HMI 插件源码（`DvrPage` 界面、`DvrAdapter` 适配接口、`DdpaiClient` 盯盯拍实现、`DvrAgent` 注入入口）
- `agent/make-plugin-car.ps1`：插件图片生成脚本
- `deploy/`：车机安装、启动、注入脚本及插件图标
- `ref/ddpai-protocol.md`：记录仪 HTTP/TCP 接口调研记录
- `docs/screenshots/`：界面效果图

## 通用适配器与设置 schema

`DvrPage` 只依赖 `agent/src/dvr/DvrAdapter.java`，不绑定具体品牌：

- `DvrAdapter`：定义热点连接、设备信息、文件列表、缩略图、实时流、回放、照片、删除和设置读写等能力。
- `DdpaiClient`：盯盯拍 MINI3S 参考实现，品牌相关的 IP、热点脚本、CGI 路径、RTSP 流和 gstreamer 管线集中在这里。
- `DvrPage`：通用原生界面。设置页按 `fetchSettings()` 返回的 `SettingsSchema` 动态渲染：
  - `toggle`：开关项，点击后在 `on/off` 间切换；
  - `choice`：选项项，点击弹出选项列表；
  - 每个 `SettingItem` 包含 `key/label/type/value/options/hint`，显示值通过 `displayValue()` 映射，保存时调用 `saveSetting(key, value)`。

新增其他品牌时，实现自己的 `XxxClient implements DvrAdapter`，把设置项组装成 `SettingsSchema` 并完成 `saveSetting()` 映射，最后修改 `DvrAdapter.create()` 返回新实现即可，`DvrPage` 不需要改品牌逻辑。
