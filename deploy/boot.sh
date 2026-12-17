#!/bin/sh
# DvrAgent 注入器（oneshot）：
#   等 HMI java 起来 -> 稍等 borderfix 先注入 -> Attach 到 MIBMain -> 注册「行车记录仪」「VW HUB」原生应用
#   agent 常驻在 HMI JVM 内，本脚本完成后退出。
DIR=/data/dvr-panel-agent
LOG=$DIR/boot.log

[ -f "$LOG" ] && [ "$(wc -c < "$LOG" 2>/dev/null || echo 0)" -ge 131072 ] && mv -f "$LOG" "$LOG.1" 2>/dev/null
log() { echo "$(date '+%F %T') $*" >> "$LOG" 2>/dev/null; }

log "=== dvr-agent boot start ==="

i=0
pid=""
while [ "$i" -lt 180 ]; do
  pid=$(ps -eo pid,args 2>/dev/null | awk '/de\.vw\.mib\.MIBMain/ && !/awk/ {print $1; exit}')
  [ -z "$pid" ] && pid=$(ps 2>/dev/null | awk '/de\.vw\.mib\.MIBMain/ && !/awk/ {print $1; exit}')
  [ -n "$pid" ] && break
  sleep 1
  i=$((i + 1))
done
if [ -z "$pid" ]; then
  log "no MIBMain after 180s"
  exit 1
fi
log "hmi pid=$pid"

# 给 30-borderfix 留出注入时间，避免两个 Attach 同时操作
sleep 12

reply=/tmp/dvr-panel-agent.reply
rm -f "$reply" /tmp/dvr-panel-agent.reply.pending
tries=0
while [ "$tries" -lt 8 ]; do
  tries=$((tries + 1))
  opts=$(printf 'install\n%s\n%s' "$reply" "$DIR/dvr-agent.jar")
  out=$(/lge/hmi/jvm/bin/java -cp "/lge/hmi/jvm/lib/tools.jar:$DIR/attach-loader.jar" \
      carplay.loader.AttachLoader --pid "$pid" --agent "$DIR/dvr-agent.jar" --options "$opts" 2>&1)
  rc=$?
  log "try=$tries attach_rc=$rc out=$(printf '%s' "$out" | tr '\n' ' ')"
  r=0
  while [ "$r" -lt 20 ]; do
    [ -s "$reply" ] && break
    sleep 1
    r=$((r + 1))
  done
  if [ -s "$reply" ]; then
    res=$(cat "$reply" | tr '\n' ' ')
    log "reply=$res"
    case "$res" in
      MENU_REGISTERED*)
        echo "$res" > /tmp/dvr-panel-agent.done
        log "=== dvr-agent installed ==="
        exit 0
        ;;
      *ERROR*) log "agent error, retry" ;;
    esac
  else
    log "no reply"
  fi
  sleep 3
done
log "failed after $tries tries"
exit 1