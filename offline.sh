#!/bin/bash

# 离线部署脚本：与 install.sh 的安装逻辑基本一致，区别在于不联网下载 gost 二进制，
# 而是直接使用与本脚本一起解压出来的本地 ./gost 文件（来自离线包 zip）。
# 用法：bash offline.sh -a <服务器地址> -s <密钥> [-p <SOCKS5 或 SSH 代理，如 socks5://127.0.0.1:1080、ssh://root:pass@1.2.3.4:22>]

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
INSTALL_DIR="/etc/gost"

# Carry over only a spool belonging to the same credential or a confirmed rotation.
traffic_spool_sha() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum | awk '{print $1}'
  else
    shasum -a 256 | awk '{print $1}'
  fi
}

previous_config_matches_node() {
  local fingerprint
  [[ -n "$1" ]] || return 1
  [[ "$1" != "$SECRET" ]] || return 0
  [[ -n "${ROTATE_FROM:-}" ]] || return 1
  fingerprint=$(printf '%s' "$1" | traffic_spool_sha)
  [[ "$fingerprint" =~ ^[0-9a-f]{64}$ ]] || return 2
  [[ ",$ROTATE_FROM," == *,"$fingerprint",* ]]
}

link_previous_traffic_spool() {
  local old_address old_secret old_spool new_spool
  old_secret="$1"
  old_address=$(LC_ALL=C grep -Eo '"addr"[[:space:]]*:[[:space:]]*"[^"]*"' "$CONFIG_FILE" |
    sed -E 's/^[^:]*:[[:space:]]*"([^"]*)"$/\1/')
  [[ -n "$old_address" ]] || return 0
  old_spool=$(printf '%s' "http://$old_address/flow/upload?secret=$old_secret" | traffic_spool_sha)
  [[ "$old_spool" =~ ^[0-9a-f]{64}$ ]] || return 1
  [[ -d "$INSTALL_DIR/.traffic-outbox/$old_spool" ]] || return 0
  new_spool=$(printf '%s' "http://$SERVER_ADDR/flow/upload?secret=$SECRET" | traffic_spool_sha)
  [[ "$new_spool" =~ ^[0-9a-f]{64}$ ]] || return 1
  [[ "$old_spool" != "$new_spool" ]] || return 0
  (umask 077; mkdir -p "$INSTALL_DIR/.traffic-outbox/$new_spool" &&
    printf '%s\n' "$old_spool" >> "$INSTALL_DIR/.traffic-outbox/$new_spool/.previous-spools")
}

while getopts "a:s:p:r:" opt; do
  case $opt in
    a) SERVER_ADDR="$OPTARG" ;;
    s) SECRET="$OPTARG" ;;
    p) PROXY="$OPTARG" ;;
    r) ROTATE_FROM="$OPTARG" ;;
    *) echo "无效参数"; exit 1 ;;
  esac
done

INSTALL_REVISION=""
if [[ -n "${GOST_INSTALL_SETTINGS:-}" ]]; then
  if [[ ! "$GOST_INSTALL_SETTINGS" =~ ^(0|[1-9][0-9]{0,18}),[01],[01],[01],[01]$ ]]; then
    echo "面板安装设置格式不正确" >&2
    exit 1
  fi
  IFS=, read -r INSTALL_REVISION INSTALL_HTTP INSTALL_TLS INSTALL_SOCKS INSTALL_SS <<< "$GOST_INSTALL_SETTINGS"
fi

if [[ -z "$SERVER_ADDR" || -z "$SECRET" ]]; then
  echo "请输入配置参数："
  [[ -z "$SERVER_ADDR" ]] && read -p "服务器地址: " SERVER_ADDR
  [[ -z "$SECRET" ]] && read -p "密钥: " SECRET
  if [[ -z "$SERVER_ADDR" || -z "$SECRET" ]]; then
    echo "参数不完整，操作取消。"
    exit 1
  fi
fi

if [[ ! -f "$SCRIPT_DIR/gost" ]]; then
  echo "未找到本地 gost 文件，请确认 offline.sh 与 gost 二进制解压在同一目录下。"
  exit 1
fi

echo "开始离线部署 GOST..."

mkdir -p "$INSTALL_DIR"

# 停止并禁用已有服务
if systemctl list-units --full -all 2>/dev/null | grep -Fq "gost.service"; then
  echo "检测到已存在的gost服务"
  systemctl stop gost 2>/dev/null && echo "停止服务"
  systemctl disable gost 2>/dev/null && echo "禁用自启"
fi

# 删除旧文件，使用本地已解压的二进制
[[ -f "$INSTALL_DIR/gost" ]] && echo "删除旧文件 gost" && rm -f "$INSTALL_DIR/gost"
cp "$SCRIPT_DIR/gost" "$INSTALL_DIR/gost"
chmod +x "$INSTALL_DIR/gost"
echo "已安装本地 gost 二进制"

# 打印版本
echo "gost 版本：$($INSTALL_DIR/gost -V)"

# 从面板取得整组设置；仅在凭证匹配时读取本地设置。
CONFIG_FILE="$INSTALL_DIR/config.json"
PROTOCOL_SETTINGS=""
SETTINGS_REVISION=0
if [[ -f "$CONFIG_FILE" ]]; then
  PREVIOUS_SECRET=$(LC_ALL=C grep -Eo '"secret"[[:space:]]*:[[:space:]]*"[^"]*"' "$CONFIG_FILE" | sed -E 's/^[^:]*:[[:space:]]*"([^"]*)"$/\1/')
  if previous_config_matches_node "$PREVIOUS_SECRET"; then
    if ! link_previous_traffic_spool "$PREVIOUS_SECRET"; then
      echo "保存旧流量补送目录失败，未覆盖现有配置" >&2
      exit 1
    fi
    PROTOCOL_SETTINGS=$(LC_ALL=C grep -Eo '"(http|tls|socks|ss)"[[:space:]]*:[[:space:]]*[01][[:space:]]*([,}]|$)' "$CONFIG_FILE" |
      sed -E 's/[[:space:]]*[,}]$//' |
      awk '{ printf ",\n  %s", $0 }')
    SETTINGS_REVISION=$(LC_ALL=C grep -Eo '"settingsRevision"[[:space:]]*:[[:space:]]*[0-9]+' "$CONFIG_FILE" | sed -E 's/[^:]*:[[:space:]]*//')
    SETTINGS_REVISION=${SETTINGS_REVISION:-0}
    PREVIOUS_PROXY=$(LC_ALL=C grep -Eo '"proxy"[[:space:]]*:[[:space:]]*"[^"]*"' "$CONFIG_FILE" | sed -E 's/^[^:]*:[[:space:]]*"([^"]*)"$/\1/')
    if [[ -n "${INSTALL_REVISION:-}" && "$INSTALL_REVISION" -lt "$SETTINGS_REVISION" ]]; then
      PROXY=$PREVIOUS_PROXY
    elif [[ -z "${INSTALL_REVISION:-}" ]]; then
      if [[ -z ${PROXY+x} ]]; then
        PROXY=$PREVIOUS_PROXY
      elif [[ "$PREVIOUS_PROXY" != "$PROXY" ]]; then
        # 手动指定的代理用于初次连接，面板仍可下发其已保存的整组设置。
        SETTINGS_REVISION=0
      fi
    fi
  elif [[ $? -ne 1 ]]; then
    echo "无法验证旧节点凭证，未覆盖现有配置" >&2
    exit 1
  fi
fi
if [[ -n "${INSTALL_REVISION:-}" && "$INSTALL_REVISION" -ge "$SETTINGS_REVISION" ]]; then
  SETTINGS_REVISION=$INSTALL_REVISION
  PROTOCOL_SETTINGS=$(printf ',\n  "http": %s,\n  "tls": %s,\n  "socks": %s,\n  "ss": %s' \
    "$INSTALL_HTTP" "$INSTALL_TLS" "$INSTALL_SOCKS" "$INSTALL_SS")
fi
echo "写入配置: config.json"
cat > "$CONFIG_FILE" <<EOF
{
  "addr": "$SERVER_ADDR",
  "secret": "$SECRET",
  "settingsRevision": ${SETTINGS_REVISION}${PROTOCOL_SETTINGS}$( [[ -n "$PROXY" ]] && printf ',\n  "proxy": "%s"' "$PROXY" )
}
EOF

# 写入 gost.json
GOST_CONFIG="$INSTALL_DIR/gost.json"
if [[ -f "$GOST_CONFIG" ]]; then
  echo "跳过配置文件: gost.json (已存在)"
else
  echo "创建新配置: gost.json"
  cat > "$GOST_CONFIG" <<EOF
{}
EOF
fi

# 加强权限
chmod 600 "$INSTALL_DIR"/*.json

# 创建 systemd 服务
SERVICE_FILE="/etc/systemd/system/gost.service"
cat > "$SERVICE_FILE" <<EOF
[Unit]
Description=Gost Proxy Service
After=network.target

[Service]
WorkingDirectory=$INSTALL_DIR
ExecStart=$INSTALL_DIR/gost
Restart=on-failure

[Install]
WantedBy=multi-user.target
EOF

# 启动服务
systemctl daemon-reload
systemctl enable gost
systemctl start gost

# 检查状态
echo "检查服务状态..."
if systemctl is-active --quiet gost; then
  echo "离线部署完成，gost服务已启动并设置为开机启动。"
  echo "配置目录: $INSTALL_DIR"
  echo "服务状态: $(systemctl is-active gost)"
else
  echo "gost服务启动失败，请执行以下命令查看日志："
  echo "journalctl -u gost -f"
fi
