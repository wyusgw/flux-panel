#!/bin/bash

# 离线部署脚本：与 install.sh 的安装逻辑基本一致，区别在于不联网下载 gost 二进制，
# 而是直接使用与本脚本一起解压出来的本地 ./gost 文件（来自离线包 zip）。
# 用法：bash offline.sh -a <服务器地址> -s <密钥> [-p <SOCKS5 或 SSH 代理，如 socks5://127.0.0.1:1080、ssh://root:pass@1.2.3.4:22>]

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
INSTALL_DIR="/etc/gost"
SERVICE_FILE="/etc/systemd/system/gost.service"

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
  old_address=${old_address#*://}
  local new_address=${SERVER_ADDR#*://}
  old_spool=$(printf '%s' "http://${old_address%/}/flow/upload?secret=$old_secret" | traffic_spool_sha)
  [[ "$old_spool" =~ ^[0-9a-f]{64}$ ]] || return 1
  [[ -d "$INSTALL_DIR/.traffic-outbox/$old_spool" ]] || return 0
  new_spool=$(printf '%s' "http://${new_address%/}/flow/upload?secret=$SECRET" | traffic_spool_sha)
  [[ "$new_spool" =~ ^[0-9a-f]{64}$ ]] || return 1
  [[ "$old_spool" != "$new_spool" ]] || return 0
  local aliases="$INSTALL_DIR/.traffic-outbox/$new_spool/.previous-spools"
  backup_deployment_file "$aliases" || return 1
  mkdir -p -- "${aliases%/*}" && printf '%s\n' "$old_spool" >> "$aliases"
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

prepare_install_files() {
  local CONFIG_FILE="$INSTALL_DIR/config.json" PROTOCOL_SETTINGS="" SETTINGS_REVISION=0
  local PREVIOUS_SECRET PREVIOUS_PROXY
  if [[ -f "$CONFIG_FILE" ]]; then
    PREVIOUS_SECRET=$(LC_ALL=C grep -Eo '"secret"[[:space:]]*:[[:space:]]*"[^"]*"' "$CONFIG_FILE" | sed -E 's/^[^:]*:[[:space:]]*"([^"]*)"$/\1/')
    if previous_config_matches_node "$PREVIOUS_SECRET"; then
      if ! link_previous_traffic_spool "$PREVIOUS_SECRET"; then
        echo "保存旧流量补送目录失败，未覆盖现有配置" >&2
        return 1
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
      return 1
    fi
  fi
  if [[ -n "${INSTALL_REVISION:-}" && "$INSTALL_REVISION" -ge "$SETTINGS_REVISION" ]]; then
    SETTINGS_REVISION=$INSTALL_REVISION
    PROTOCOL_SETTINGS=$(printf ',\n  "http": %s,\n  "tls": %s,\n  "socks": %s,\n  "ss": %s' \
      "$INSTALL_HTTP" "$INSTALL_TLS" "$INSTALL_SOCKS" "$INSTALL_SS")
  fi
  echo "写入配置: config.json"
  cat > "$stage/config.json" <<EOF || return 1
{
  "addr": "$SERVER_ADDR",
  "secret": "$SECRET",
  "settingsRevision": ${SETTINGS_REVISION}${PROTOCOL_SETTINGS}$( [[ -n "$PROXY" ]] && printf ',\n  "proxy": "%s"' "$PROXY" )
}
EOF

  if [[ ! -f "$INSTALL_DIR/gost.json" ]]; then
    printf '{}\n' > "$stage/gost.json" || return 1
  fi

  cat > "$stage/gost.service" <<EOF || return 1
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
  chmod 644 "$stage/gost.service"
}

prepare_gost_binary() {
  if ! cp -- "$SCRIPT_DIR/gost" "$1"; then
    echo "复制离线包中的 GOST 程序失败。" >&2
    return 1
  fi
}

# install.sh 与 offline.sh 都可独立运行，两边使用同一套部署和回滚流程。
backup_deployment_file() {
  local path="$1"
  if [[ -e "$path" || -L "$path" ]]; then
    cp -a -- "$path" "$backup/${path##*/}" || return 1
  fi
  restore_paths+=("$path")
}

start_gost_and_wait() {
  local pid
  systemctl start gost || return 1
  pid=$(systemctl show --property=MainPID gost) || return 1
  [[ "$pid" =~ ^MainPID=[1-9][0-9]*$ ]] || return 1

  # Type=simple 可能在进程退出前报告启动成功，确认短暂等待后仍是同一个进程。
  sleep 1 || return 1
  systemctl is-active --quiet gost &&
    [[ "$(systemctl show --property=MainPID gost)" == "$pid" ]]
}

rollback_deployment() {
  local failed=0 enable_failed=0 path saved
  if (( start_attempted )) && ! systemctl stop gost; then
    return 1
  fi
  if (( enable_attempted )) && [[ "$previous_enabled" != enabled ]]; then
    systemctl disable gost || enable_failed=1
  fi
  if (( restore_files )); then
    for path in "${restore_paths[@]}"; do
      saved="$backup/${path##*/}"
      rm -f -- "$path" || { failed=1; continue; }
      if [[ -e "$saved" || -L "$saved" ]]; then
        cp -a -- "$saved" "$path" || failed=1
      fi
    done
    if [[ "$mode" == install ]]; then
      systemctl daemon-reload || failed=1
    fi
  fi
  if (( enable_attempted )) && [[ "$previous_enabled" == enabled-runtime ]]; then
    systemctl --runtime enable gost || enable_failed=1
  fi
  if (( previous_active && stop_attempted && !failed )); then
    if ! systemctl is-active --quiet gost; then
      systemctl reset-failed gost >/dev/null 2>&1 || :
      start_gost_and_wait || failed=1
    fi
  fi
  (( !failed && !enable_failed ))
}

finish_deployment() {
  local result="$1" keep_backup=0
  if (( result != 0 )); then
    if ! rollback_deployment; then
      keep_backup=1
      echo "自动回滚未完成，备份目录：$backup" >&2
    elif (( stop_attempted || restore_files )); then
      echo "已恢复部署前的文件和服务状态。" >&2
    fi
  fi
  if [[ -n "$stage" ]] && (( !keep_backup )); then
    rm -rf -- "$stage" || echo "无法清理临时部署目录：$stage" >&2
  fi
  rmdir -- "$lock_dir" || echo "无法清理 GOST 部署锁：$lock_dir" >&2
  exit "$result"
}

deploy_gost() (
  local mode="$1" stage="" backup="" version path previous_enabled=""
  local lock_dir="$INSTALL_DIR/.deploy-lock"
  local previous_active=0 stop_attempted=0 restore_files=0 start_attempted=0 enable_attempted=0
  local -a restore_paths=()

  mkdir -p -- "$INSTALL_DIR" || exit 1
  umask 077
  if ! mkdir -- "$lock_dir"; then
    echo "无法取得 GOST 部署锁，请检查是否已有部署正在运行：$lock_dir" >&2
    exit 1
  fi
  trap 'finish_deployment "$?"' EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
  stage=$(mktemp -d "$INSTALL_DIR/.deploy.XXXXXX") || exit 1
  backup="$stage/previous"
  mkdir -- "$backup" || exit 1

  prepare_gost_binary "$stage/gost" || exit 1
  if ! chmod 755 "$stage/gost" || ! version=$("$stage/gost" -V) || [[ "$version" != gost\ * ]]; then
    echo "新 GOST 程序无法运行，请检查机器架构和安装包。" >&2
    exit 1
  fi
  echo "gost 版本：$version"

  previous_enabled=$(systemctl is-enabled gost 2>/dev/null) || :
  if systemctl is-active --quiet gost; then
    previous_active=1
  fi
  if (( previous_active )) || [[ -e "$SERVICE_FILE" || -L "$SERVICE_FILE" ]] ||
    systemctl cat gost >/dev/null 2>&1; then
    stop_attempted=1
    systemctl stop gost || exit 1
  fi

  for path in "$INSTALL_DIR/gost" "$INSTALL_DIR/config.json" "$INSTALL_DIR/gost.json"; do
    backup_deployment_file "$path" || exit 1
  done
  if [[ "$mode" == install ]]; then
    backup_deployment_file "$SERVICE_FILE" || exit 1
  fi
  restore_files=1

  if [[ "$mode" == install ]]; then
    prepare_install_files || exit 1
    mv -f -- "$stage/config.json" "$INSTALL_DIR/config.json" || exit 1
    if [[ -f "$stage/gost.json" ]]; then
      mv -f -- "$stage/gost.json" "$INSTALL_DIR/gost.json" || exit 1
    else
      chmod 600 "$INSTALL_DIR/gost.json" || exit 1
    fi
    mv -f -- "$stage/gost.service" "$SERVICE_FILE" || exit 1
    systemctl daemon-reload || exit 1
  fi
  mv -f -- "$stage/gost" "$INSTALL_DIR/gost" || exit 1

  start_attempted=1
  if ! start_gost_and_wait; then
    echo "gost 服务启动失败，请用 journalctl -u gost 查看日志。" >&2
    exit 1
  fi
  if [[ "$mode" == install ]]; then
    enable_attempted=1
    systemctl enable gost || exit 1
  fi
)

echo "开始离线部署 GOST..."
deploy_gost install || exit $?
echo "离线部署完成，gost 服务已启动并设置为开机启动。"
echo "配置目录: $INSTALL_DIR"
cat <<'USAGE'
------------------------------------------
离线节点管理方法:
------------------------------------------
systemctl start gost         - 启动节点
systemctl stop gost          - 停止节点
systemctl restart gost       - 重启节点
systemctl status gost        - 查看节点状态
systemctl enable gost        - 设置节点开机自启
systemctl disable gost       - 取消节点开机自启
journalctl -u gost -f        - 实时查看节点日志
/etc/gost/gost -V            - 查看节点版本
------------------------------------------
USAGE
