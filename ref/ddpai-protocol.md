# 盯盯拍 App 解包得到的本地协议（vv8.2.7.1021）

来源：`D:\Downloads\盯盯拍 - vv8.2.7.1021.apk` 解包，`classes4.dex` 反汇编 + `assets/function/dev/fw_function_dev_ddp_mini3.xml`。
未在真机验证，全部以上车 `probe-dashcam.sh` 实测为准。

## 地址

- 车机/手机直连记录仪热点后的网关：App 里出现 `192.168.1.254`（另有 4G/其它型号的 192.168.42.123 / 192.168.43.1）；上车先看 `ip route` 的网关。
- HTTP 端口 80，接口分两类：`/cgi-bin/Config.cgi`（属性/目录）与 `/vcam/cmd.cgi?cmd=API_xxx`（命令）。
- RTSP：App 默认 `rtsp://192.72.1.1/liveRTSP/v1`，另有 `rtsp://<ip>:554/xxx.mov`、`rtsp://<ip>:8554/camera` 模板；实际路径待实测。

## 查询（Config.cgi?action=get&property=...）

- 设备信息：`Net.WIFI_AP.SSID`、`Net.WIFI_AP.CryptoKey`、`Camera.Menu.FWVersion`、`Camera.Menu.MacAddr`、`Camera.Menu.Sn`、`Camera.Menu.Uuid`、`Camera.Menu.Model`
- 存储：`Camera.Menu.SD0.total`、`Camera.Menu.SD0.surplus`、`Camera.Menu.SD0.*`
- 其它：`Camera.Auth.Status`、`Camera.Rear.status`、`Camera.Menu.AccConnectStatus`、`Camera.Preview.Source.1.Camid`、`HeartBeat`

## 文件列表（Config.cgi?action=dir）

```
/cgi-bin/Config.cgi?action=dir&property=Normal&format=all&backward=0&count=16&from=0
```
- property：`Normal`（普通录像）、`event`（紧急）、`photo`（照片）、`Parking`（停车监控）
- 后路：`action=reardir&property=...`
- 返回是 XML，用 SAX 解析：`<file>` 节点，属性有 `format`、`time`；子元素有 `<name>`、`<delete>`（yes/no）、`<time>`（`yyyy-MM-dd HH:mm:ss`，同时用于算 start/end 和拼文件名）
- App 从文件名（如 `G_20260617161153_B_xxx.MP4`）里用 `yyyyMMddHHmmss` 解析拍摄时刻

## 命令（/vcam/cmd.cgi?cmd=API_xxx）

| cmd | 附加参数（custom 部分） | 用途 |
|---|---|---|
| `API_GetBaseInfo` | `custom=1&cmd=3014` | 基础信息 |
| `API_QueryWifiSsidPwd` | | 查热点 SSID / 密码 |
| `API_GetStorageInfo` | | 存储信息 |
| `API_GetWifiIp` | | Wi-Fi IP |
| `API_SyncDate` | `custom=1&cmd=3005&str=<时间>` | 同步时间 |
| `API_CameraCapture` | `custom=1&cmd=1001` | 拍照 |
| `API_RecordOpt` | `custom=1&cmd=2001&par=<...>` | 录像控制 |
| `API_SetLockFile` | | 锁定文件 |
| `API_MmcFormat` | `custom=1&cmd=3010&par=1` | 格式化 SD |

## 设置（Config.cgi?action=set&property=...&value=...）

- 麦克风：`Camera.Menu.DDP_MIC`
- 格式化 SD：`Camera.Menu.SD0` = `format`
- 恢复出厂：`Camera.Menu.DDP_Reset` = `Reset`
- 时间：`TimeSettings` = `<时间>`
- 抓拍：`Video` = `capture`
- 固件升级模式：`UIMode` = `UPDATEFW`
- Wi-Fi：`Net.WIFI_AP.SSID` / `Net.WIFI_AP.CryptoKey`；`Net` = `reset`
- 其它 property/value 名（分辨率、循环时长、灵敏度等）藏在 App 的字符串表里，需要时再挖

## 缩略图 / 文件

- 缩略图：列表 XML 里 `<name>` 被存成 `s3ThumbUrl`，下载时把路径里的 `/SD` 替换成 `/thumb`（即 `http://<ip>/thumb/...`）
- 文件下载/播放：走 `ITransport.download(url, ...)`，URL 由设备 IP + 文件名拼接；播放走本地 `HttpMediaProxy` 代理（`http://%s/` + Range），具体路径待实测
- mini3 能力（`fw_function_dev_ddp_mini3.xml`）：`function_thumb`、`function_support_mp4`、`function_support_multidownload`、`function_support_2kplus`、`function_download_not_limit`、`function_support_quicktransport`、`function_support_record_croping`

## App 另有内置的 AI 技能文档（assets/shared/skills）

`connect-device`、`manage-device-files`、`play-realtime-video`、`query-device-status`、`modify-device-config`、`remote-capture-photo`、`manage-storage` 等 12 篇 SKILL.md；对功能语义（文件分类、紧急事件、分辨率/灵敏度设置项名称）有参考价值，但实际接口走的是 App 内部 `mobile_command`，不含 HTTP 细节。