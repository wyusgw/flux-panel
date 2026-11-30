#!/bin/bash

# 获取系统架构
get_architecture() {
    ARCH=$(uname -m)
    case $ARCH in
        x86_64)
            echo "amd64"
            ;;
        aarch64|arm64)
            echo "arm64"
            ;;
        *)
            echo "amd64"  # 默认使用 amd64
            ;;
    esac
}

# 发布时由 CI 替换成实际版本和节点程序的校验值；直接从源码运行时保持占位符，不做校验
RELEASE_TAG="__RELEASE_TAG__"
GOST_SHA256_AMD64="__GOST_SHA256_AMD64__"
GOST_SHA256_ARM64="__GOST_SHA256_ARM64__"

# 构建下载地址：校验值只对应这个版本，所以要固定版本，不能用 latest
build_download_url() {
    local ARCH=$(get_architecture)
    if [[ "$RELEASE_TAG" == __* ]]; then
        echo "https://github.com/wyusgw/flux-panel/releases/latest/download/gost-${ARCH}"
    else
        echo "https://github.com/wyusgw/flux-panel/releases/download/${RELEASE_TAG}/gost-${ARCH}"
    fi
}

# 校验下载的节点程序：程序可能来自第三方加速镜像，且以 root 运行，不一致就不能使用
verify_download() {
  local file="$1"
  local expected
  case "$(get_architecture)" in
    arm64) expected="$GOST_SHA256_ARM64" ;;
    *) expected="$GOST_SHA256_AMD64" ;;
  esac
  if [[ "$expected" == __* ]]; then
    echo "警告：当前脚本没有校验值，跳过校验。"
    return 0
  fi
  if ! command -v sha256sum >/dev/null 2>&1; then
    echo "缺少 sha256sum，无法校验下载的文件。"
    return 1
  fi
  local actual
  actual=$(sha256sum "$file" | awk '{print $1}')
  if [[ "$actual" != "$expected" ]]; then
    echo "校验失败，已丢弃该文件。"
    return 1
  fi
  return 0
}

# GitHub 加速镜像列表，按顺序依次尝试，全部失败则回退到 GitHub 原始地址
MIRROR_PREFIXES=("https://ghfast.top/" "https://gh-proxy.com/" "https://ghproxy.net/")

# 下载地址
RAW_DOWNLOAD_URL=$(build_download_url)
INSTALL_DIR="/etc/gost"
SERVICE_FILE="/etc/systemd/system/gost.service"
COUNTRY=$(curl -s https://ipinfo.io/country)

# 依次尝试镜像/原始地址下载，某个地址下载成功即停止
download_with_fallback() {
  local output="$1"
  local candidates=()

  if [ "$COUNTRY" = "CN" ]; then
    for prefix in "${MIRROR_PREFIXES[@]}"; do
      candidates+=("${prefix}${RAW_DOWNLOAD_URL}")
    done
  fi
  candidates+=("$RAW_DOWNLOAD_URL")

  for url in "${candidates[@]}"; do
    echo "尝试从以下地址下载: $url"
    if curl -fL "$url" -o "$output" && [[ -s "$output" ]] && verify_download "$output"; then
      return 0
    fi
    rm -f "$output"
  done
  return 1
}



# 显示菜单
show_menu() {
  echo "==============================================="
  echo "              管理脚本"
  echo "==============================================="
  echo "请选择操作："
  echo "1. 安装"
  echo "2. 更新"  
  echo "3. 卸载"
  echo "4. 退出"
  echo "==============================================="
}

# 删除脚本自身
delete_self() {
  echo ""
  echo "操作已完成，正在清理脚本文件..."
  SCRIPT_PATH="$(readlink -f "$0" 2>/dev/null || realpath "$0" 2>/dev/null || echo "$0")"
  sleep 1
  rm -f "$SCRIPT_PATH" && echo "脚本文件已删除" || echo "删除脚本文件失败"
}

# 检查并安装 tcpkill
check_and_install_tcpkill() {
  # 检查 tcpkill 是否已安装
  if command -v tcpkill &> /dev/null; then
    return 0
  fi
  
  # 检测操作系统类型
  OS_TYPE=$(uname -s)
  
  # 检查是否需要 sudo
  if [[ $EUID -ne 0 ]]; then
    SUDO_CMD="sudo"
  else
    SUDO_CMD=""
  fi
  
  if [[ "$OS_TYPE" == "Darwin" ]]; then
    if command -v brew &> /dev/null; then
      brew install dsniff &> /dev/null
    fi
    return 0
  fi
  
  # 检测 Linux 发行版并安装对应的包
  if [ -f /etc/os-release ]; then
    . /etc/os-release
    DISTRO=$ID
  elif [ -f /etc/redhat-release ]; then
    DISTRO="rhel"
  elif [ -f /etc/debian_version ]; then
    DISTRO="debian"
  else
    return 0
  fi
  
  case $DISTRO in
    ubuntu|debian)
      $SUDO_CMD apt update &> /dev/null
      $SUDO_CMD apt install -y dsniff &> /dev/null
      ;;
    centos|rhel|fedora)
      if command -v dnf &> /dev/null; then
        $SUDO_CMD dnf install -y dsniff &> /dev/null
      elif command -v yum &> /dev/null; then
        $SUDO_CMD yum install -y dsniff &> /dev/null
      fi
      ;;
    alpine)
      $SUDO_CMD apk add --no-cache dsniff &> /dev/null
      ;;
    arch|manjaro)
      $SUDO_CMD pacman -S --noconfirm dsniff &> /dev/null
      ;;
    opensuse*|sles)
      $SUDO_CMD zypper install -y dsniff &> /dev/null
      ;;
    gentoo)
      $SUDO_CMD emerge --ask=n net-analyzer/dsniff &> /dev/null
      ;;
    void)
      $SUDO_CMD xbps-install -Sy dsniff &> /dev/null
      ;;
  esac
  
  return 0
}


# 获取用户输入的配置参数
get_config_params() {
  if [[ -z "$SERVER_ADDR" || -z "$SECRET" ]]; then
    echo "请输入配置参数："
    
    if [[ -z "$SERVER_ADDR" ]]; then
      read -p "服务器地址: " SERVER_ADDR
    fi
    
    if [[ -z "$SECRET" ]]; then
      read -p "密钥: " SECRET
    fi
    
    if [[ -z "$SERVER_ADDR" || -z "$SECRET" ]]; then
      echo "参数不完整，操作取消。"
      exit 1
    fi
  fi
}

# 解析命令行参数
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
  echo "下载 gost 中..."
  if ! download_with_fallback "$1"; then
    echo "下载失败，请检查网络或下载链接。" >&2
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

# 安装功能
install_gost() {
  echo "开始安装 GOST..."
  get_config_params
  check_and_install_tcpkill
  deploy_gost install || return 1
  echo "安装完成，gost 服务已启动并设置为开机启动。"
  echo "配置目录: $INSTALL_DIR"
}

# 更新功能
update_gost() {
  echo "开始更新 GOST..."
  if [[ ! -d "$INSTALL_DIR" ]]; then
    echo "GOST 未安装，请先选择安装。" >&2
    return 1
  fi
  check_and_install_tcpkill
  deploy_gost update || return 1
  echo "更新完成，gost 服务已重新启动。"
}

# 卸载功能
uninstall_gost() {
  echo "开始卸载 GOST..."
  
  read -p "确认卸载 GOST 吗？此操作将删除所有相关文件 (y/N): " confirm
  if [[ "$confirm" != "y" && "$confirm" != "Y" ]]; then
    echo "取消卸载"
    return 0
  fi

  # 停止并禁用服务
  if systemctl list-units --full -all | grep -Fq "gost.service"; then
    echo "停止并禁用服务..."
    systemctl stop gost 2>/dev/null
    systemctl disable gost 2>/dev/null
  fi

  # 删除服务文件
  if [[ -f "/etc/systemd/system/gost.service" ]]; then
    rm -f "/etc/systemd/system/gost.service"
    echo "删除服务文件"
  fi

  # 删除安装目录
  if [[ -d "$INSTALL_DIR" ]]; then
    rm -rf "$INSTALL_DIR"
    echo "删除安装目录: $INSTALL_DIR"
  fi

  # 重载 systemd
  systemctl daemon-reload

  echo "卸载完成"
}

# 主逻辑
main() {
  # 如果提供了命令行参数，直接执行安装
  if [[ -n "$SERVER_ADDR" && -n "$SECRET" ]]; then
    install_gost || exit $?
    delete_self
    exit 0
  fi

  # 显示交互式菜单
  while true; do
    show_menu
    read -p "请输入选项 (1-4): " choice

    case $choice in
      1)
        install_gost || exit $?
        delete_self
        exit 0
        ;;
      2)
        update_gost || exit $?
        delete_self
        exit 0
        ;;
      3)
        uninstall_gost
        delete_self
        exit 0
        ;;
      4)
        echo "退出脚本"
        delete_self
        exit 0
        ;;
      *)
        echo "无效选项，请输入 1-4"
        echo ""
        ;;
    esac
  done
}

# 执行主函数
main
