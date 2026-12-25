#!/bin/bash
# Flux Panel node manager

# 获取系统架构
get_architecture() {
    local arch
    arch=$(uname -m) || return 1
    case "$arch" in
        x86_64|amd64)
            echo "amd64"
            ;;
        aarch64|arm64)
            echo "arm64"
            ;;
        *)
            echo "不支持的节点架构：${arch}（支持 amd64 和 arm64）" >&2
            return 1
            ;;
    esac
}

# 发布包首次安装使用指定标签；分支切换后从新分支选择版本。
NODE_BRANCH=${NODE_BRANCH-main}
RELEASE_TAG=""
PINNED_TAG=""
AMD64_SHA=""
ARM64_SHA=""

# GitHub 原始下载失败时依次尝试以下镜像。
MIRROR_PREFIXES=("https://ghfast.top/" "https://gh-proxy.com/" "https://ghproxy.net/")

# 下载地址
INSTALL_DIR="/etc/fluxnode"
SERVICE_FILE="/etc/systemd/system/fluxnode.service"
MENU_COMMAND="/usr/local/bin/fluxnode"

register_menu_aliases() {
  local name path
  [[ "${BASH_SOURCE[0]}" -ef "$MENU_COMMAND" ]] || return 0
  for name in FluxNode FLUXNODE; do
    path="${MENU_COMMAND%/*}/$name"
    [[ "$path" -ef "$MENU_COMMAND" ]] && continue
    if [[ -e "$path" || -L "$path" ]]; then
      echo "命令路径已被占用，未覆盖：$path" >&2
    else
      ln -s fluxnode "$path" || echo "无法注册 $name，仍可使用 fluxnode。" >&2
    fi
  done
}

# 仅从项目 API 读取分支和发布信息。分页失败时不使用不完整的列表。
node_github_rows() {
  local kind="$1" asset="$2" page=1 data rows count
  command -v python3 >/dev/null || { echo "查询 GitHub 版本和分支需要 python3。" >&2; return 1; }
  while true; do
    data=$(curl --proto '=https' --proto-redir '=https' -fsSL --connect-timeout 10 --max-time 30 \
      "https://api.github.com/repos/wyusgw/flux-panel/$kind?per_page=100&page=$page") || return 1
    rows=$(python3 -X utf8 -c '
import json, re, sys
kind, branch, asset = sys.argv[1:]
items = json.load(sys.stdin)
if not isinstance(items, list):
    sys.exit(1)
print(len(items))
for item in items:
    if kind == "branches":
        name, sha = item["name"], item["commit"]["sha"]
        if not name or re.search(r"[\x00-\x1f\x7f]", name) or not re.fullmatch("[0-9a-f]{40}", sha):
            sys.exit(1)
        print(name, sha, sep="\t")
        continue
    if item.get("draft") is not False or (branch == "main" and item.get("prerelease") is not False):
        continue
    if item.get("target_commitish") not in (branch, "refs/heads/" + branch):
        continue
    tag, date = item.get("tag_name"), item.get("published_at")
    if not date or not re.fullmatch(r"[0-9T:Z-]+", date) or not re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}", tag or ""):
        continue
    for f in item.get("assets", []):
        digest = f.get("digest") or ""
        if f.get("name") == asset and re.fullmatch("sha256:[0-9a-f]{64}", digest):
            print(date, tag, digest[7:], sep="\t")
            break
' "$kind" "$NODE_BRANCH" "$asset" <<< "$data") || return 1
    count=${rows%%$'\n'*}
    if [[ "$rows" != "$count" ]]; then printf '%s\n' "${rows#*$'\n'}"; fi
    (( count == 100 )) || break
    page=$((page + 1))
  done
}

# 依次尝试镜像/原始地址下载，某个地址下载成功即停止
download_with_fallback() {
  local output="$1" arch="$2" tag="$RELEASE_TAG" expected="" digest prefix url metadata pair
  local asset="fluxnode_$arch" releases="https://github.com/wyusgw/flux-panel/releases"
  local rows newest="" published candidate checksum
  local candidates=() curl_opts=(--proto '=https' --proto-redir '=https' --connect-timeout 10)
  if [[ -n "$tag" ]]; then
    [[ "$tag" =~ ^[A-Za-z0-9._-]+$ ]] || return 1
    if [[ "$tag" == "$PINNED_TAG" ]]; then
      case "$arch" in amd64) expected="$AMD64_SHA" ;; arm64) expected="$ARM64_SHA" ;; esac
    fi
  else
    rows=$(node_github_rows releases "$asset") || return 1
    while IFS=$'\t' read -r published candidate checksum; do
      if [[ "$published" > "$newest" ]]; then
        newest=$published
        tag=$candidate
        expected=$checksum
      fi
    done <<< "$rows"
    if [[ -z "$tag" ]]; then
      echo "分支 $NODE_BRANCH 没有包含 $asset 及校验值的可用发布版本，已停止操作。" >&2
      return 1
    fi
    echo "分支 $NODE_BRANCH 对应节点版本：$tag"
  fi
  if [[ -z "$expected" ]]; then
    metadata=$(curl "${curl_opts[@]}" -fsSL --max-time 20 "https://api.github.com/repos/wyusgw/flux-panel/releases/tags/$tag") || return 1
    pair=$(python3 -c '
import json, sys
release = json.load(sys.stdin)
digest = next(a["digest"] for a in release["assets"] if a["name"] == sys.argv[1])
assert digest.startswith("sha256:")
print(release["tag_name"], digest[7:])
' "$asset" <<< "$metadata") || return 1
    local checksum_tag
    read -r checksum_tag expected <<< "$pair"
    [[ -z "$tag" || "$checksum_tag" == "$tag" ]] || return 1
    tag="$checksum_tag"
  fi
  [[ "$tag" =~ ^[A-Za-z0-9._-]+$ && "$expected" =~ ^[0-9a-f]{64}$ ]] || return 1
  local binary_url="$releases/download/$tag/$asset"
  candidates+=("$binary_url")
  for prefix in "${MIRROR_PREFIXES[@]}"; do
    candidates+=("$prefix$binary_url")
  done

  for url in "${candidates[@]}"; do
    echo "尝试从以下地址下载: $url"
    if curl "${curl_opts[@]}" --max-time 180 -fL "$url" -o "$output" && [[ -s "$output" ]] && digest=$(sha256sum "$output") && [[ "${digest%% *}" == "$expected" ]]; then
      return 0
    fi
    rm -f "$output"
  done
  return 1
}



node_installed() {
  [[ -f "$INSTALL_DIR/fluxnode" && -x "$INSTALL_DIR/fluxnode" && -f "$SERVICE_FILE" ]]
}

node_version() {
  local reported
  if reported=$("$INSTALL_DIR/fluxnode" -node-version 2>/dev/null) &&
      [[ "$reported" =~ ^[0-9]+\.[0-9]+\.[0-9]+([.][0-9]{8}T[0-9]{6}Z)?$ ]]; then
    printf '%s\n' "$reported"
  else
    echo "版本未知"
  fi
}

show_node_version() {
  local details
  printf '节点程序版本：%s\n' "$(node_version)"
  if [[ ${1:-} == details ]]; then
    details=$("$INSTALL_DIR/fluxnode" -V) || return 1
    printf '核心版本：%s\n' "${details#fluxnode }"
  fi
}

show_node_status() {
  local properties key value load="" active="" enabled=""
  local runtime_label="无法查询" startup_label="无法查询"
  local color="" startup_color="" reset=$'\033[0m'
  if ! node_installed; then
    runtime_label="未安装"
    startup_label="不适用"
    color=$'\033[31m'
  elif properties=$(systemctl show "fluxnode.service" -p LoadState -p ActiveState -p UnitFileState 2>/dev/null); then
    while IFS='=' read -r key value; do
      case "$key" in
        LoadState) load="$value" ;;
        ActiveState) active="$value" ;;
        UnitFileState) enabled="$value" ;;
      esac
    done <<< "$properties"

    if [[ "$load" == not-found && "$active" == inactive ]]; then
      runtime_label="服务未加载"
      color=$'\033[31m'
      startup_label="不适用"
    else
      case "$active" in
        active) runtime_label="已运行"; color=$'\033[32m' ;;
        inactive) runtime_label="未运行"; color=$'\033[31m' ;;
        failed) runtime_label="运行失败"; color=$'\033[31m' ;;
        activating) runtime_label="启动中" ;;
        deactivating) runtime_label="停止中" ;;
        reloading) runtime_label="重新加载中" ;;
        ?*) runtime_label="$active" ;;
      esac
      case "$enabled" in
        enabled) startup_label="已启用"; startup_color=$'\033[32m' ;;
        disabled) startup_label="未启用"; startup_color=$'\033[31m' ;;
        enabled-runtime) startup_label="仅本次启动有效" ;;
        masked) startup_label="已屏蔽" ;;
        masked-runtime) startup_label="本次启动已屏蔽" ;;
        static) startup_label="静态服务（由依赖触发）" ;;
        ?*) startup_label="$enabled" ;;
      esac
    fi
  fi
  if [[ ! -t 1 ]]; then
    color=""
    startup_color=""
  fi
  printf 'FluxNode 运行状态：%s%s%s\n' "$color" "$runtime_label" "${color:+$reset}"
  if [[ ${1:-true} == true ]]; then
    if [[ $# == 0 ]] && node_installed; then show_node_version; fi
    printf '开机自启：%s%s%s\n' "$startup_color" "$startup_label" "${startup_color:+$reset}"
  fi
}

read_menu_choice() {
  local prompt="请输入选择 [$1]"
  if [[ -t 0 ]]; then printf '%s：' "$prompt" >&2; fi
  read -r choice || return 1
  if [[ -z "$choice" ]]; then
    printf '\033[31m%s\033[0m\n' "$prompt"
  fi
}

menu_item() {
  local green="" reset=""
  if [[ -t 1 ]]; then
    green=$'\033[32m'
    reset=$'\033[0m'
  fi
  printf '  %s%-3s%s %s\n' "$green" "$1." "$reset" "$2"
}

show_menu() {
  local divider="————————————————————" green="" reset="" version=""
  if [[ -t 1 ]]; then
    green=$'\033[32m'
    reset=$'\033[0m'
  fi
  if [[ "$1" == true ]]; then
    version=$(node_version)
    if [[ "$version" == [0-9]* ]]; then version="v$version"; fi
    version=" [fluxnode: $version]"
  fi
  printf '\n  %sFluxNode 节点管理脚本%s [分支 · %s]%s\n' "$green" "$version" "${NODE_BRANCH:-未指定}" "$reset"
  echo "--- https://github.com/wyusgw/flux-panel ---"
  menu_item 1 "安装节点"
  if [[ "$1" == true ]]; then
    menu_item 2 "更新节点程序"
    menu_item 3 "卸载"
    menu_item 4 "更新管理脚本"
    echo "$divider"
    menu_item 5 "编辑节点配置"
    menu_item 6 "查看节点日志"
    menu_item 7 "启动节点"
    menu_item 8 "停止节点"
    menu_item 9 "重启节点"
    menu_item 10 "查看节点状态"
    echo "$divider"
    menu_item 11 "设置开机自启"
    menu_item 12 "取消开机自启"
    echo "$divider"
    menu_item 13 "查看节点版本"
    menu_item 14 "切换节点分支"
  else
    menu_item 2 "更新管理脚本"
    menu_item 3 "卸载"
    menu_item 4 "切换节点分支"
    echo "$divider"
  fi
  menu_item 0 "退出脚本"
  echo
  show_node_status "$1"
  echo
}

wait_for_menu() {
  [[ -t 0 ]] || return 0
  printf '\n\033[33m按回车返回主菜单：\033[0m' >&2
  read -r _
}

# 固定到列表中对应的提交，替换前验证脚本，避免切换到无法切回的旧版。
replace_node_manager() (
  local branch="$1" sha="$2" stage url
  [[ "$sha" =~ ^[0-9a-f]{40}$ ]] || return 1
  url="https://raw.githubusercontent.com/wyusgw/flux-panel/$sha/scripts/fluxnode.sh"
  stage=$(mktemp -d "${MENU_COMMAND%/*}/.fluxnode.XXXXXX") || return 1
  trap 'rm -rf -- "$stage"' EXIT
  if ! curl --proto '=https' --proto-redir '=https' -fsSL --connect-timeout 10 --max-time 120 -o "$stage/source" "$url" ||
     ! grep -Fqx '# Flux Panel node manager' "$stage/source" ||
     ! grep -Fqx 'switch_node_branch() {' "$stage/source" || ! bash -n "$stage/source"; then
    echo "目标管理脚本不可用或不支持分支切换，已保留原脚本。" >&2
    return 1
  fi
  {
    head -n 1 "$stage/source" &&
    printf 'NODE_BRANCH=%q\n' "$branch" &&
    tail -n +2 "$stage/source"
  } > "$stage/fluxnode" || return 1
  bash -n "$stage/fluxnode" && chmod 755 "$stage/fluxnode" || return 1
  if ! cmp -s "$stage/fluxnode" "$MENU_COMMAND"; then
    mv -f -- "$stage/fluxnode" "$MENU_COMMAND" || return 1
  fi
  register_menu_aliases
)

update_menu_command() {
  local rows name sha
  if [[ -z "$NODE_BRANCH" ]]; then
    echo "发布标签未记录分支，请先选择节点分支。" >&2
    return 1
  fi
  rows=$(node_github_rows branches "") || return 1
  while IFS=$'\t' read -r name sha; do
    if [[ "$name" == "$NODE_BRANCH" ]]; then
      replace_node_manager "$name" "$sha" || return 1
      echo "管理脚本已更新，输入 fluxnode 即可打开新版菜单。"
      return 0
    fi
  done <<< "$rows"
  echo "找不到当前分支，请重新选择节点分支。" >&2
  return 1
}

switch_node_branch() {
  local choice rows name sha label index confirm count=0
  local -a branches=() commits=()
  if [[ ! "${BASH_SOURCE[0]}" -ef "$MENU_COMMAND" ]]; then
    echo "请先使用 install.sh 安装管理命令，再运行 fluxnode 切换分支。" >&2
    return 0
  fi
  printf '\n当前节点分支：%s\n' "${NODE_BRANCH:-未指定}"
  echo "仅切换管理脚本及下载来源，安装或更新节点程序时才会应用该分支的发布版本。"
  echo "正在从 GitHub 获取分支列表..."
  if ! rows=$(node_github_rows branches "") || [[ -z "$rows" ]]; then
    echo "获取分支列表失败，已保留当前分支。" >&2
    return 0
  fi
  echo "————————————————————"
  while IFS=$'\t' read -r name sha; do
    branches+=("$name")
    commits+=("$sha")
    count=$((count + 1))
    label="$name"
    if [[ "$name" == "$NODE_BRANCH" ]]; then label+="（当前分支）"; fi
    menu_item "$count" "$label"
  done <<< "$rows"
  echo "————————————————————"
  menu_item 0 "返回主菜单（回车返回）"
  while true; do
    read_menu_choice "$count" || return 0
    [[ -n "$choice" && "$choice" != 0 ]] || return 0
    if [[ "$choice" =~ ^[1-9][0-9]*$ && ${#choice} -le ${#count} ]] && (( choice <= count )); then
      index=$((choice - 1))
      name=${branches[index]}
      break
    fi
    echo "无效选项，请输入 0-$count"
  done
  if [[ "$name" == "$NODE_BRANCH" ]]; then
    echo "当前已是 $name 分支。"
    return 0
  fi
  read -r -p "确认切换节点分支到 $name？(y/N): " confirm || return 0
  [[ "$confirm" == [yY] ]] || return 0
  replace_node_manager "$name" "${commits[index]}" || return 0
  echo "已切换到 $name 分支，正在重新打开管理菜单。"
  exec "$MENU_COMMAND"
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

  if [[ ! -f "$INSTALL_DIR/fluxnode.json" ]]; then
    printf '{}\n' > "$stage/fluxnode.json" || return 1
  fi
}

prepare_node_service() {
  cat > "$stage/fluxnode.service" <<EOF || return 1
[Unit]
Description=FluxNode Service
After=network.target

[Service]
WorkingDirectory=$INSTALL_DIR
ExecStart=$INSTALL_DIR/fluxnode
Restart=on-failure

[Install]
WantedBy=multi-user.target
EOF
  chmod 644 "$stage/fluxnode.service"
}

prepare_node_binary() {
  echo "正在下载 FluxNode..."
  if ! download_with_fallback "$1" "$2"; then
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

start_node_and_wait() {
  local pid
  systemctl "${1:-start}" "fluxnode" || return 1
  pid=$(systemctl show --property=MainPID "fluxnode") || return 1
  [[ "$pid" =~ ^MainPID=[1-9][0-9]*$ ]] || return 1

  # Type=simple 可能在进程退出前报告启动成功，确认短暂等待后仍是同一个进程。
  sleep 1 || return 1
  systemctl is-active --quiet "fluxnode" &&
    [[ "$(systemctl show --property=MainPID "fluxnode")" == "$pid" ]]
}

control_node_service() (
  local action="$1" lock_dir="$INSTALL_DIR/.deploy-lock"
  [[ -f "$SERVICE_FILE" ]] || { echo "未找到节点服务，请先安装 FluxNode。" >&2; return 1; }
  mkdir -- "$lock_dir" || { echo "无法取得部署锁，请稍后重试。" >&2; return 1; }
  trap 'rmdir -- "$lock_dir"' EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
  if [[ "$action" == stop ]]; then
    systemctl stop "fluxnode" || return 1
    [[ "$(systemctl show -p ActiveState "fluxnode")" == ActiveState=inactive ]] || return 1
    echo "节点已停止。"
  else
    start_node_and_wait "$action" || return 1
    echo "节点已启动并正在运行。"
  fi
)

rollback_deployment() {
  local failed=0 enable_failed=0 path saved
  if (( start_attempted )) && ! systemctl stop "fluxnode"; then
    return 1
  fi
  if (( enable_attempted )) && [[ "$previous_enabled" != enabled ]]; then
    systemctl disable "fluxnode" || enable_failed=1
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
    systemctl --runtime enable "fluxnode" || enable_failed=1
  fi
  if (( previous_active && stop_attempted && !failed )); then
    if ! systemctl is-active --quiet "fluxnode"; then
      systemctl reset-failed "fluxnode" >/dev/null 2>&1 || :
      start_node_and_wait || failed=1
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
  rmdir -- "$lock_dir" || echo "无法清理 FluxNode 部署锁：$lock_dir" >&2
  exit "$result"
}

deploy_node() (
  local mode="$1" stage="" backup="" version path previous_enabled=""
  local lock_dir="$INSTALL_DIR/.deploy-lock"
  local previous_active=0 stop_attempted=0 restore_files=0 start_attempted=0 enable_attempted=0
  local -a restore_paths=()

  local arch
  arch=$(get_architecture) || exit 1
  check_and_install_tcpkill
  [[ ! -L "$INSTALL_DIR" && ! -L "$SERVICE_FILE" ]] || { echo "节点安装路径不能是符号链接。" >&2; exit 1; }
  mkdir -p -- "$INSTALL_DIR" || exit 1
  umask 077
  if ! mkdir -- "$lock_dir"; then
    echo "无法取得 FluxNode 部署锁，请检查是否已有部署正在运行：$lock_dir" >&2
    exit 1
  fi
  trap 'finish_deployment "$?"' EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
  stage=$(mktemp -d "$INSTALL_DIR/.deploy.XXXXXX") || exit 1
  backup="$stage/previous"
  mkdir -- "$backup" || exit 1

  prepare_node_binary "$stage/fluxnode" "$arch" || exit 1
  if ! chmod 755 "$stage/fluxnode" || ! version=$("$stage/fluxnode" -V) || [[ "$version" != fluxnode\ * ]]; then
    echo "新 FluxNode 程序无法运行，请检查机器架构和安装包。" >&2
    exit 1
  fi
  echo "节点版本：$version"

  previous_enabled=$(systemctl is-enabled fluxnode 2>/dev/null) || :
  if systemctl is-active --quiet fluxnode; then
    previous_active=1
  fi
  if (( previous_active )) || [[ -e "$SERVICE_FILE" || -L "$SERVICE_FILE" ]] ||
    systemctl cat fluxnode >/dev/null 2>&1; then
    stop_attempted=1
    systemctl stop fluxnode || exit 1
  fi

  for path in "$INSTALL_DIR/fluxnode" "$INSTALL_DIR/config.json" "$INSTALL_DIR/fluxnode.json"; do
    backup_deployment_file "$path" || exit 1
  done
  if [[ "$mode" == install ]]; then
    backup_deployment_file "$SERVICE_FILE" || exit 1
  fi
  restore_files=1

  if [[ "$mode" == install ]]; then
    prepare_install_files || exit 1
    mv -f -- "$stage/config.json" "$INSTALL_DIR/config.json" || exit 1
    if [[ -f "$stage/fluxnode.json" ]]; then
      mv -f -- "$stage/fluxnode.json" "$INSTALL_DIR/fluxnode.json" || exit 1
    else
      chmod 600 "$INSTALL_DIR/fluxnode.json" || exit 1
    fi
    prepare_node_service || exit 1
    mv -f -- "$stage/fluxnode.service" "$SERVICE_FILE" || exit 1
    systemctl daemon-reload || exit 1
  fi
  mv -f -- "$stage/fluxnode" "$INSTALL_DIR/fluxnode" || exit 1

  start_attempted=1
  if ! start_node_and_wait; then
    echo "FluxNode 服务启动失败，请用 journalctl -u fluxnode 查看日志。" >&2
    exit 1
  fi
  if [[ "$mode" == install ]]; then
    enable_attempted=1
    systemctl enable fluxnode || exit 1
  fi
)

# 编辑独立副本，在保存时复用部署锁和服务回滚流程。
edit_node_config() (
  local config="$INSTALL_DIR/config.json" editor="${VISUAL:-${EDITOR:-vi}}"
  local mode=edit stage="" backup="" lock_dir="$INSTALL_DIR/.deploy-lock"
  local previous_active=0 stop_attempted=0 restore_files=0 start_attempted=0 enable_attempted=0
  local -a restore_paths=()

  [[ -f "$config" ]] || { echo "找不到节点配置，请先安装 FluxNode。" >&2; return 1; }
  command -v python3 >/dev/null || { echo "编辑配置需要 python3 校验 JSON。" >&2; return 1; }
  umask 077
  mkdir -- "$lock_dir" || { echo "无法取得 FluxNode 部署锁。" >&2; return 1; }
  trap 'finish_deployment "$?"' EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
  stage=$(mktemp -d "$INSTALL_DIR/.edit.XXXXXX") || return 1
  backup="$stage/previous"
  mkdir -- "$backup" && backup_deployment_file "$config" || return 1
  cp -- "$backup/config.json" "$stage/config.json" || return 1
  python3 -c '
import os, shlex, shutil, sys
editor, filename = sys.argv[1:]
try:
    args = [editor] if shutil.which(editor) else shlex.split(editor)
    if not args:
        raise ValueError("编辑器命令为空")
    os.execvp(args[0], args + [filename])
except (OSError, ValueError) as error:
    sys.exit(f"无法启动编辑器：{error}")
' "$editor" "$stage/config.json" || return 1
  if cmp -s "$backup/config.json" "$stage/config.json"; then
    echo "配置未修改。"
    return 0
  fi

  python3 - "$stage/config.json" <<'PYCONFIG' || return 1
import json
import sys

try:
    with open(sys.argv[1], encoding="utf-8") as source:
        config = json.load(source)
    if not isinstance(config, dict):
        raise ValueError("配置必须是 JSON 对象")
    for key in ("addr", "secret"):
        if not isinstance(config.get(key), str) or not config[key].strip():
            raise ValueError(f"{key} 必须是非空字符串")
    if not isinstance(config.get("proxy", ""), str):
        raise ValueError("proxy 必须是字符串")
    for key in ("http", "tls", "socks", "ss"):
        value = config.get(key, 0)
        if type(value) is not int or value not in (0, 1):
            raise ValueError(f"{key} 必须是 0 或 1")
    revision = config.get("settingsRevision", 0)
    if type(revision) is not int or not 0 <= revision < 2**63:
        raise ValueError("settingsRevision 必须是非负的 64 位整数")
except (ValueError, OSError) as error:
    sys.exit(f"配置校验失败：{error}")
PYCONFIG
  chmod 600 "$stage/config.json" || return 1
  local state
  state=$(systemctl show -p ActiveState "fluxnode") || return 1
  case "$state" in
    ActiveState=active)
      previous_active=1
      stop_attempted=1
      systemctl stop "fluxnode" || return 1
      ;;
    ActiveState=inactive|ActiveState=failed) ;;
    *) echo "服务状态正在变化或无法查询，请稍后重试。" >&2; return 1 ;;
  esac
  if ! cmp -s "$backup/config.json" "$config"; then
    echo "节点配置在编辑期间已改变，请重新打开编辑。" >&2
    return 1
  fi
  mv -f -- "$stage/config.json" "$config" || return 1
  restore_files=1
  if (( previous_active )); then
    start_attempted=1
    start_node_and_wait || return 1
    echo "配置已保存，FluxNode 已重新启动。"
  else
    echo "配置已保存，下次启动 FluxNode 时生效。"
  fi
)

show_usage() {
  cat <<'USAGE'
------------------------------------------
管理脚本使用方法:
------------------------------------------
fluxnode                       - 显示管理菜单 (功能更多)
fluxnode start                 - 启动节点
fluxnode stop                  - 停止节点
fluxnode restart               - 重启节点
fluxnode status                - 查看节点状态
fluxnode enable                - 设置节点开机自启
fluxnode disable               - 取消节点开机自启
fluxnode log                   - 查看节点日志
fluxnode generate > rules.json - 从当前转发配置生成 JSON 文件
fluxnode update                - 更新节点
fluxnode update x.x.x          - 更新到指定发布标签
fluxnode install               - 安装节点
fluxnode uninstall             - 卸载节点
fluxnode version               - 查看节点版本
------------------------------------------
USAGE
}

# 安装功能
install_node() {
  register_menu_aliases
  echo "开始安装 FluxNode..."
  get_config_params
  deploy_node install || return 1
  echo "安装完成，FluxNode 服务已启动并设置为开机启动。"
  echo "配置目录: $INSTALL_DIR"
  show_usage
}

# 更新功能
update_node() {
  echo "开始更新 FluxNode..."
  if ! node_installed; then
    echo "FluxNode 未安装，请先选择安装。" >&2
    return 1
  fi
  local RELEASE_TAG="${1:-$RELEASE_TAG}"
  if [[ -n "$NODE_BRANCH" && -z "${1:-}" ]]; then RELEASE_TAG=""; fi
  deploy_node update || return 1
  echo "更新完成，FluxNode 服务已重新启动。"
}

# 卸载功能
confirm_uninstall() {
  local confirm=""
  read -r -p "完全卸载 FluxNode 并删除节点配置、待补送流量及管理脚本？(y/N): " confirm || return 1
  if [[ "$confirm" != [yY] ]]; then
    echo "取消卸载"
    return 1
  fi
}

uninstall_node() (
  local state fragment unit_status=0
  local lock_dir="$INSTALL_DIR/.deploy-lock"
  mkdir -p -- "$INSTALL_DIR" || return 1
  mkdir -- "$lock_dir" || { echo "无法取得部署锁，请等待当前操作结束。" >&2; return 1; }
  trap 'rmdir -- "$lock_dir"' EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
  state=$(systemctl show -p LoadState -p ActiveState -p FragmentPath "fluxnode.service") || unit_status=$?
  if (( unit_status != 0 && unit_status != 4 )); then
    echo "无法查询 FluxNode 服务状态，卸载中止。" >&2
    return 1
  fi
  if ! grep -Fxq 'LoadState=not-found' <<< "$state" ||
     ! grep -Fxq 'ActiveState=inactive' <<< "$state"; then
    fragment=$(sed -n 's/^FragmentPath=//p' <<< "$state")
    if [[ -n "$fragment" && "$fragment" != "$SERVICE_FILE" && ! "$fragment" -ef "$SERVICE_FILE" ]]; then
      echo "fluxnode.service 来自其他部署，卸载中止：$fragment" >&2
      return 1
    fi
    systemctl stop "fluxnode.service" || return 1
    state=$(systemctl show -p ActiveState "fluxnode.service") || return 1
    [[ "$state" == ActiveState=inactive ]] || { echo "FluxNode 尚未停止。" >&2; return 1; }
  fi
  if [[ -e "$SERVICE_FILE" || -L "$SERVICE_FILE" ]]; then
    systemctl disable "fluxnode.service" || return 1
    rm -f -- "$SERVICE_FILE" || return 1
  fi
  # 安装脚本的 WantedBy=multi-user.target；清理悬空链接。
  local wants="${SERVICE_FILE%/*}/multi-user.target.wants/fluxnode.service"
  if [[ -L "$wants" && ! -e "$wants" ]]; then
    rm -- "$wants" || return 1
  fi
  systemctl daemon-reload || return 1
  find "$INSTALL_DIR" -mindepth 1 -maxdepth 1 ! -name '.deploy-lock' -exec rm -rf -- {} + || return 1
  rmdir -- "$lock_dir" || return 1
  trap - EXIT
  rmdir -- "$INSTALL_DIR" || return 1
  local alias_path
  for alias_path in "${MENU_COMMAND%/*}"/{FluxNode,FLUXNODE}; do
    if [[ -L "$alias_path" && "$(readlink "$alias_path")" == fluxnode ]]; then
      rm -- "$alias_path" || return 1
    fi
  done
  rm -f -- "$MENU_COMMAND" || return 1
  echo "节点服务、配置和管理命令已卸载。"
)

view_node_logs() {
  local choice lines
  local -a options=()
  while true; do
    menu_item 1 "最近 24 小时"
    menu_item 2 "完整日志"
    menu_item 3 "最后 N 行"
    menu_item 0 "返回主菜单（回车返回）"
    read_menu_choice 0-3 || return 0
    case "$choice" in
      1) options=(--since "24 hours ago"); break ;;
      2) break ;;
      3)
        while true; do
          read -r -p "请输入行数[1-10000]:" lines || return 0
          [[ -n "$lines" ]] || return 0
          if [[ "$lines" =~ ^[1-9][0-9]{0,4}$ ]] && (( lines <= 10000 )); then
            options=(-n "$lines")
            break
          fi
          echo "请输入 1 至 10000 之间的整数。"
        done
        break
        ;;
      0|4|"") return 0 ;;
      *) echo "无效选项，请输入 0-3" ;;
    esac
  done
  journalctl -u "fluxnode.service" --no-pager "${options[@]}" || return 1
  if [[ ${1:-} == menu ]]; then wait_for_menu || return 0; fi
}

# 主逻辑
main() {
  local choice installed choices
  while true; do
    if node_installed; then
      installed=true
      choices="0-14"
    else
      installed=false
      choices="0-4"
    fi
    show_menu "$installed"
    read_menu_choice "$choices" || return 0
    if [[ "$installed" == false && "$choice" != [0-4] && -n "$choice" ]]; then
      echo "无效选项，请输入 $choices"
      continue
    fi

    case $choice in
      1) install_node ;;
      2)
        if [[ "$installed" == false ]]; then
          update_menu_command
          return $?
        fi
        update_node
        ;;
      3)
        confirm_uninstall || continue
        uninstall_node
        return $?
        ;;
      4)
        if [[ "$installed" == false ]]; then switch_node_branch; continue; fi
        update_menu_command
        return $?
        ;;
      5) edit_node_config ;;
      6)
        view_node_logs menu && continue
        echo "读取 FluxNode 服务日志失败。" >&2
        ;;
      7) control_node_service start || echo "启动失败，可通过选项 6 查看节点日志。" >&2 ;;
      8) control_node_service stop || echo "停止失败，请检查节点状态。" >&2 ;;
      9) control_node_service restart || echo "重启失败，可通过选项 6 查看节点日志。" >&2 ;;
      10) systemctl --no-pager status fluxnode.service ;;
      11) systemctl enable fluxnode.service && echo "已启用开机自启。" ;;
      12) systemctl disable fluxnode.service && echo "已取消开机自启。" ;;
      13) show_node_version details ;;
      14) switch_node_branch; continue ;;
      "") return 0 ;;
      0) echo "退出脚本"; return 0 ;;
      *) echo "无效选项，请输入 $choices"; continue ;;
    esac
    wait_for_menu || return 0
  done
}

if [[ ${1:-} == install ]]; then
  shift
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
  if [[ -n "${FLUX_NODE_INSTALL_SETTINGS:-}" ]]; then
    if [[ ! "$FLUX_NODE_INSTALL_SETTINGS" =~ ^(0|[1-9][0-9]{0,18}),[01],[01],[01],[01]$ ]]; then
      echo "面板安装设置格式不正确" >&2
      exit 1
    fi
    IFS=, read -r INSTALL_REVISION INSTALL_HTTP INSTALL_TLS INSTALL_SOCKS INSTALL_SS <<< "$FLUX_NODE_INSTALL_SETTINGS"
  fi
  install_node
else
  case "${1:-}" in
    "") main ;;
    update)
      if (( $# > 2 )) || [[ $# == 2 && ! $2 =~ ^[A-Za-z0-9._-]+$ ]]; then
        echo "用法：fluxnode update [发布标签]" >&2
        exit 2
      fi
      update_node "${2:-}"
      ;;
    *)
      (( $# == 1 )) || { show_usage >&2; exit 2; }
      case "$1" in
        start|stop|restart) control_node_service "$1" ;;
        status) show_node_status ;;
        enable|disable) systemctl "$1" "fluxnode.service" ;;
        log) view_node_logs ;;
        generate) python3 -m json.tool "$INSTALL_DIR/fluxnode.json" ;;
        uninstall) confirm_uninstall || exit 0; uninstall_node ;;
        version) show_node_version details ;;
        help|-h|--help) show_usage ;;
        *) show_usage >&2; exit 2 ;;
      esac
      ;;
  esac
fi
