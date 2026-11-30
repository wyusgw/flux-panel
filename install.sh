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

# 安装功能
install_gost() {
  echo "开始安装 GOST..."
  get_config_params

    # 检查并安装 tcpkill
  check_and_install_tcpkill
  

  mkdir -p "$INSTALL_DIR"

  # 停止并禁用已有服务
  if systemctl list-units --full -all | grep -Fq "gost.service"; then
    echo "检测到已存在的gost服务"
    systemctl stop gost 2>/dev/null && echo "停止服务"
    systemctl disable gost 2>/dev/null && echo "禁用自启"
  fi

  # 删除旧文件
  [[ -f "$INSTALL_DIR/gost" ]] && echo "删除旧文件 gost" && rm -f "$INSTALL_DIR/gost"

  # 下载 gost
  echo "下载 gost 中..."
  if ! download_with_fallback "$INSTALL_DIR/gost"; then
    echo "下载失败，请检查网络或下载链接。"
    exit 1
  fi
  chmod +x "$INSTALL_DIR/gost"
  echo "下载完成"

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
    echo "安装完成，gost服务已启动并设置为开机启动。"
    echo "配置目录: $INSTALL_DIR"
    echo "服务状态: $(systemctl is-active gost)"
  else
    echo "gost服务启动失败，请执行以下命令查看日志："
    echo "journalctl -u gost -f"
  fi
}

# 更新功能
update_gost() {
  echo "开始更新 GOST..."
  
  if [[ ! -d "$INSTALL_DIR" ]]; then
    echo "GOST 未安装，请先选择安装。"
    return 1
  fi
  
  # 检查并安装 tcpkill
  check_and_install_tcpkill

  # 先下载新版本
  echo "下载最新版本..."
  if ! download_with_fallback "$INSTALL_DIR/gost.new"; then
    echo "下载失败。"
    return 1
  fi

  # 停止服务
  if systemctl list-units --full -all | grep -Fq "gost.service"; then
    echo "停止 gost 服务..."
    systemctl stop gost
  fi

  # 替换文件
  mv "$INSTALL_DIR/gost.new" "$INSTALL_DIR/gost"
  chmod +x "$INSTALL_DIR/gost"
  
  # 打印版本
  echo "新版本：$($INSTALL_DIR/gost -V)"

  # 重启服务
  echo "重启服务..."
  systemctl start gost
  
  echo "更新完成，服务已重新启动。"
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
    install_gost
    delete_self
    exit 0
  fi

  # 显示交互式菜单
  while true; do
    show_menu
    read -p "请输入选项 (1-4): " choice

    case $choice in
      1)
        install_gost
        delete_self
        exit 0
        ;;
      2)
        update_gost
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
