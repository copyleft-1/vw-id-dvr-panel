#!/bin/sh
# 行车记录仪原生 HMI 插件安装脚本（车机侧，root 执行）
#
# 同目录需要包含：
#   dvr-agent.jar  attach-loader.jar  dvr.png  boot.sh  run.sh  manifest
#
# 用法：
#   sh install.sh [--ssid "记录仪热点"] [--pass "热点密码"] [--start]
# 可选参数：
#   --dir DIR           安装目录（默认 /data/dvr-panel-agent）
#   --plugin-dir DIR    vwhub 插件目录（默认 /data/vwhub/plugins/80-dvr-panel）
#   --no-plugin         只安装文件，不注册 vwhub 插件
#   --start             安装后立即后台执行一次注入器
set -u
SRC_DIR=$(cd "$(dirname "$0")" 2>/dev/null && pwd)
DIR=/data/dvr-panel-agent
PLUGIN_DIR=/data/vwhub/plugins/80-dvr-panel
SSID="${DVR_SSID:-}"
PASS="${DVR_PASS:-}"
START=0
REGISTER=1

usage() {
  sed -n '2,14p' "$0" 2>/dev/null || true
}

while [ $# -gt 0 ]; do
  case "$1" in
    --ssid) [ $# -ge 2 ] || { echo "缺少 --ssid 的值"; exit 2; }; SSID=$2; shift 2 ;;
    --pass) [ $# -ge 2 ] || { echo "缺少 --pass 的值"; exit 2; }; PASS=$2; shift 2 ;;
    --dir) [ $# -ge 2 ] || { echo "缺少 --dir 的值"; exit 2; }; DIR=$2; shift 2 ;;
    --plugin-dir) [ $# -ge 2 ] || { echo "缺少 --plugin-dir 的值"; exit 2; }; PLUGIN_DIR=$2; shift 2 ;;
    --no-plugin) REGISTER=0; shift ;;
    --start) START=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "未知参数: $1"; usage; exit 2 ;;
  esac
done

if [ "$(id -u 2>/dev/null || echo 1)" != "0" ]; then
  echo "请用 root 执行（例如：su -c 'sh install.sh'）"
  exit 1
fi

if [ -z "$SRC_DIR" ] || [ ! -d "$SRC_DIR" ]; then
  echo "找不到脚本所在目录"
  exit 1
fi

for f in dvr-agent.jar attach-loader.jar dvr.png boot.sh run.sh manifest; do
  if [ ! -f "$SRC_DIR/$f" ]; then
    echo "缺少文件: $SRC_DIR/$f"
    exit 1
  fi
done

case "$SSID" in
  *'
'*) echo "--ssid 不能包含换行"; exit 2 ;;
esac
case "$PASS" in
  *'
'*) echo "--pass 不能包含换行"; exit 2 ;;
esac

mkdir -p "$DIR" || { echo "无法创建 $DIR"; exit 1; }
BACKUP=""
if [ -f "$DIR/dvr-agent.jar" ] || [ -f "$DIR/boot.sh" ]; then
  BACKUP="$DIR/backup-$(date '+%Y%m%d-%H%M%S')"
  mkdir -p "$BACKUP" 2>/dev/null || true
  for f in dvr-agent.jar attach-loader.jar dvr.png boot.sh run.sh manifest dvr.conf; do
    [ -f "$DIR/$f" ] && cp -f "$DIR/$f" "$BACKUP/$f" 2>/dev/null || true
  done
  [ -n "$BACKUP" ] && echo "已备份旧文件到 $BACKUP"
fi

cp -f "$SRC_DIR/dvr-agent.jar" "$DIR/dvr-agent.jar" || exit 1
cp -f "$SRC_DIR/attach-loader.jar" "$DIR/attach-loader.jar" || exit 1
cp -f "$SRC_DIR/dvr.png" "$DIR/dvr.png" || exit 1
cp -f "$SRC_DIR/boot.sh" "$DIR/boot.sh" || exit 1
cp -f "$SRC_DIR/run.sh" "$DIR/run.sh" || exit 1
cp -f "$SRC_DIR/manifest" "$DIR/manifest" || exit 1
chmod 755 "$DIR/boot.sh" "$DIR/run.sh"
chmod 644 "$DIR/dvr-agent.jar" "$DIR/attach-loader.jar" "$DIR/dvr.png" "$DIR/manifest"

# 写入记录仪热点配置（DdpaiClient 启动时读取；不写入则保留已有配置或源码占位符）
if [ -n "$SSID" ] || [ -n "$PASS" ]; then
  OLD_SSID=""
  OLD_PASS=""
  if [ -f "$DIR/dvr.conf" ]; then
    while IFS= read -r line || [ -n "$line" ]; do
      case "$line" in
        ssid=*) [ -z "$SSID" ] && OLD_SSID=${line#ssid=} ;;
        pass=*) [ -z "$PASS" ] && OLD_PASS=${line#pass=} ;;
      esac
    done < "$DIR/dvr.conf"
  fi
  [ -z "$SSID" ] && SSID=$OLD_SSID
  [ -z "$PASS" ] && PASS=$OLD_PASS
  umask 077
  {
    [ -n "$SSID" ] && printf 'ssid=%s\n' "$SSID"
    [ -n "$PASS" ] && printf 'pass=%s\n' "$PASS"
  } > "$DIR/dvr.conf"
  chmod 600 "$DIR/dvr.conf"
  echo "已写入 $DIR/dvr.conf"
fi

if [ ! -f "$DIR/dvr.conf" ]; then
  echo "提示：尚未配置记录仪热点，请创建 $DIR/dvr.conf，内容为："
  echo "  ssid=你的记录仪热点"
  echo "  pass=你的热点密码"
fi

if [ "$REGISTER" = "1" ]; then
  mkdir -p "$PLUGIN_DIR" || exit 1
  cp -f "$SRC_DIR/run.sh" "$PLUGIN_DIR/run.sh" || exit 1
  cp -f "$SRC_DIR/manifest" "$PLUGIN_DIR/manifest" || exit 1
  chmod 755 "$PLUGIN_DIR/run.sh"
  chmod 644 "$PLUGIN_DIR/manifest"
  echo "已注册 vwhub 插件: $PLUGIN_DIR"
  if [ ! -f /data/vwhub/bootstrap.sh ]; then
    echo "注意：未找到 /data/vwhub/bootstrap.sh，插件文件已写入，但需要你的车机有 vwhub 启动入口才会自动执行"
  fi
fi

sh -n "$DIR/boot.sh" || { echo "boot.sh 语法检查失败"; exit 1; }
sh -n "$DIR/run.sh" || { echo "run.sh 语法检查失败"; exit 1; }
echo "安装完成：$DIR"

if [ "$START" = "1" ]; then
  nohup /bin/sh "$DIR/boot.sh" >/dev/null 2>&1 &
  echo "已后台启动注入器，日志: $DIR/boot.log"
else
  echo "下一步：重启车机/HMI，或执行 /bin/sh $DIR/boot.sh & 立即注入"
fi
exit 0