#!/bin/bash
# Flux Panel manager
set -e

# 解决 macOS 下 tr 可能出现的非法字节序列问题
export LANG=en_US.UTF-8
export LC_ALL=C

# 每页输出记录数及本分支最新的发布日期和标签。GitHub 的 published_at 为 UTC。
panel_release_page() {
  if command -v jq >/dev/null; then
    jq -er --arg branch "$1" '
      if type != "array" then error("invalid release list") else . end |
      length as $count |
      map(select(.draft == false and (.prerelease == false or $branch != "main") and
        (.target_commitish == $branch or .target_commitish == ("refs/heads/" + $branch)) and
        (.published_at | type == "string") and (.tag_name | type == "string"))) |
      max_by(.published_at) | [$count, .published_at, .tag_name] | @tsv'
  elif command -v python3 >/dev/null; then
    python3 -X utf8 -c '
import json, sys
branch = sys.argv[1]
items = json.load(sys.stdin)
if not isinstance(items, list):
    sys.exit(1)
matches = (r for r in items if r.get("draft") is False
           and (branch != "main" or r.get("prerelease") is False)
           and r.get("target_commitish") in (branch, "refs/heads/" + branch)
           and isinstance(r.get("published_at"), str) and isinstance(r.get("tag_name"), str))
latest = max(matches, key=lambda r: r["published_at"], default={})
print(len(items), latest.get("published_at", ""), latest.get("tag_name", ""), sep="\t")' "$1"
  else
    echo "查询分支发布版本需要 jq 或 python3，也可通过 FLUX_PANEL_RELEASE 指定标签。" >&2
    return 1
  fi
}

resolve_panel_release() {
  local branch="$1" page=1 data row count published tag newest="" selected=""
  while true; do
    data=$(curl --proto '=https' --proto-redir '=https' -fsSL --connect-timeout 10 --max-time 30 \
      "https://api.github.com/repos/wyusgw/flux-panel/releases?per_page=100&page=$page") || return 1
    row=$(panel_release_page "$branch" <<< "$data") || return 1
    IFS=$'\t' read -r count published tag <<< "$row"
    [[ "$count" =~ ^[0-9]+$ ]] || return 1
    if [[ "$published" > "$newest" ]]; then
      newest=$published
      selected=$tag
    fi
    (( count == 100 )) || break
    page=$((page + 1))
  done
  [[ -n "$selected" ]] || return 1
  printf '%s\n' "$selected"
}

configure_downloads() {
  local branch=${panel_script_branch:-${FLUX_PANEL_BRANCH:-main}}
  local base tag=${FLUX_PANEL_RELEASE:-} prefix=""
  if [[ -z "$tag" ]]; then
    if ! tag=$(resolve_panel_release "$branch"); then
      echo "无法获取 $branch 分支的发布版本，请检查 GitHub API 或该分支是否已发布。已停止操作。" >&2
      return 1
    fi
    echo "分支 $branch 对应发布版本：$tag"
  else
    echo "使用 FLUX_PANEL_RELEASE 手动指定的版本：$tag"
  fi
  if [[ ! "$tag" =~ ^[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}$ || "$tag" == latest ]]; then
    echo "无效的面板发布标签。" >&2
    return 1
  fi
  COUNTRY=$(curl -fsS --max-time 5 https://ipinfo.io/country || true)
  if [[ "$COUNTRY" == CN ]]; then prefix="https://ghfast.top/"; fi
  base="${prefix}https://github.com/wyusgw/flux-panel/releases/download/$tag"
  PANEL_RELEASE_TAG=$tag
  DOCKER_COMPOSEV4_URL="$base/docker-compose-v4.yml"
  DOCKER_COMPOSEV6_URL="$base/docker-compose-v6.yml"
  local database_base="${prefix}https://raw.githubusercontent.com/wyusgw/flux-panel/refs/tags/$tag/database"
  INSTALL_SQL_URL="$database_base/install.sql"
  UPDATE_SQL_URL="$database_base/update.sql"
}

download_panel_asset() {
  local url="$1" target="$2" mirror="https://ghfast.top/" fallback candidate
  if [[ "$url" == "$mirror"* ]]; then fallback=${url#"$mirror"}; else fallback="$mirror$url"; fi
  for candidate in "$url" "$fallback"; do
    if curl --proto '=https' --proto-redir '=https' -fsSL --connect-timeout 10 -o "$target" "$candidate" && [[ -s "$target" ]]; then
      return 0
    fi
  done
  return 1
}

# 旧发布附件仍使用 latest，将两个面板镜像固定到本次选定的版本。
download_panel_compose() {
  local target="$1" url="$2"
  download_panel_asset "$url" "$target.download" || return 1
  # 兼容旧发布包，仅去掉标准的后端端口映射。
  sed -E '
    /^    ports:$/ {
      N
      /\n      - "\$\{BACKEND_PORT\}:6365"$/d
    }
    s#/(vite-frontend|springboot-backend):latest([[:space:]]*)$#/\1:'"$PANEL_RELEASE_TAG"'\2#
  ' "$target.download" > "$target" || return 1
  if grep -q 'BACKEND_PORT' "$target"; then
    echo "无法识别旧版后端端口映射，请检查 Compose 配置。" >&2
    return 1
  fi
  local image image_tag
  for image in vite-frontend springboot-backend; do
    image_tag=$(awk -v image="/$image:" '$1 == "image:" && index($2, image) { print substr($2, index($2, image) + length(image)) }' "$target") || return 1
    if [[ "$image_tag" != "$PANEL_RELEASE_TAG" ]]; then
      echo "Compose 镜像 $image 与发布版本 $PANEL_RELEASE_TAG 不匹配。" >&2
      return 1
    fi
  done
  rm -f -- "$target.download"
}

# 根据IPv6支持情况选择docker-compose URL
get_docker_compose_url() {
  if check_ipv6_support > /dev/null 2>&1; then
    echo "$DOCKER_COMPOSEV6_URL"
  else
    echo "$DOCKER_COMPOSEV4_URL"
  fi
}

# 检查 docker-compose 或 docker compose 命令；未检测到时询问是否自动安装
check_docker() {
  if command -v docker-compose &> /dev/null; then
    DOCKER_CMD="docker-compose"
    echo "检测到 Docker 命令：$DOCKER_CMD"
    return 0
  fi
  if command -v docker &> /dev/null && docker compose version &> /dev/null; then
    DOCKER_CMD="docker compose"
    echo "检测到 Docker 命令：$DOCKER_CMD"
    return 0
  fi

  echo "未检测到可用的 Docker 环境（docker / docker compose）。"
  if [[ ${1:-} == existing ]]; then
    return 1
  fi

  if [[ "$(uname -s)" == "Darwin" ]]; then
    echo "错误：macOS 无法自动安装，请手动安装 Docker Desktop：https://www.docker.com/products/docker-desktop"
    exit 1
  fi

  read -p "是否自动安装 Docker？(y/N): " install_docker_confirm
  if [[ ! "$install_docker_confirm" =~ ^[Yy]$ ]]; then
    echo "错误：未检测到 docker 或 docker-compose 命令。请先安装 Docker。"
    exit 1
  fi

  install_docker

  if command -v docker-compose &> /dev/null; then
    DOCKER_CMD="docker-compose"
  elif command -v docker &> /dev/null && docker compose version &> /dev/null; then
    DOCKER_CMD="docker compose"
  else
    echo "错误：Docker 自动安装后仍未检测到可用命令，请手动安装后重试。"
    exit 1
  fi

  # 刚安装完 docker 时，非 root 用户的 docker 组权限要重新登录才会生效，
  # 本次脚本后续步骤需要临时加 sudo 才能立即调用 docker
  if [[ "$DOCKER_NEEDS_SUDO" == "1" ]]; then
    DOCKER_CMD="sudo $DOCKER_CMD"
  fi
  echo "检测到 Docker 命令：$DOCKER_CMD"
}

# 使用 Docker 官方安装脚本自动安装 Docker（含 docker compose 插件），
# 国内 IP 走官方脚本自带的 Aliyun 镜像加速，与本脚本其他下载项的 CN 判断一致
install_docker() {
  echo "正在自动安装 Docker（使用官方安装脚本）..."

  local sudo_cmd=""
  if [[ $EUID -ne 0 ]]; then
    sudo_cmd="sudo"
  fi

  if [ "$COUNTRY" = "CN" ]; then
    curl -fsSL https://get.docker.com | $sudo_cmd sh -s -- --mirror Aliyun
  else
    curl -fsSL https://get.docker.com | $sudo_cmd sh
  fi

  echo "启动 Docker 服务..."
  if command -v systemctl &> /dev/null; then
    $sudo_cmd systemctl enable docker &> /dev/null || true
    $sudo_cmd systemctl start docker
  elif command -v service &> /dev/null; then
    $sudo_cmd service docker start
  fi
  sleep 2

  # 非 root 用户刚安装完 docker 组权限要重新登录才会生效，这里把当前用户加进
  # docker 组供以后使用；DOCKER_NEEDS_SUDO 供 check_docker 给本次脚本剩余步骤加 sudo
  DOCKER_NEEDS_SUDO=0
  if [[ -n "$sudo_cmd" ]]; then
    $sudo_cmd usermod -aG docker "$(whoami)" 2>/dev/null || true
    DOCKER_NEEDS_SUDO=1
  fi

  echo "Docker 安装完成"
}

# 检测系统是否支持 IPv6
check_ipv6_support() {
  echo "检测 IPv6 支持..."

  # 检查是否有 IPv6 地址（排除 link-local 地址）
  if ip -6 addr show | grep -v "scope link" | grep -q "inet6"; then
    echo "检测到系统支持 IPv6"
    return 0
  elif ifconfig 2>/dev/null | grep -v "fe80:" | grep -q "inet6"; then
    echo "检测到系统支持 IPv6"
    return 0
  else
    echo "未检测到 IPv6 支持"
    return 1
  fi
}



# 配置 Docker 启用 IPv6
configure_docker_ipv6() {
  echo "配置 Docker IPv6 支持..."

  # 检查操作系统类型
  OS_TYPE=$(uname -s)

  if [[ "$OS_TYPE" == "Darwin" ]]; then
    # macOS 上 Docker Desktop 已默认支持 IPv6
    echo "macOS Docker Desktop 默认支持 IPv6"
    return 0
  fi

  # Docker daemon 配置文件路径
  DOCKER_CONFIG="/etc/docker/daemon.json"

  # 检查是否需要 sudo
  if [[ $EUID -ne 0 ]]; then
    SUDO_CMD="sudo"
  else
    SUDO_CMD=""
  fi

  # 检查 Docker 配置文件
  if [ -f "$DOCKER_CONFIG" ]; then
    local updated stage
    if command -v jq >/dev/null; then
      updated=$($SUDO_CMD jq -s '
        if length != 1 or (.[0] | type) != "object" then error("Docker 配置须为 JSON 对象")
        else .[0] | select(.ipv6 != true) | .ipv6 = true | .["fixed-cidr-v6"] //= "fd00::/80" end
      ' "$DOCKER_CONFIG") || return 1
    elif command -v python3 >/dev/null; then
      updated=$($SUDO_CMD python3 -c '
import json, sys
with open(sys.argv[1]) as config:
    data = json.load(config)
if data.get("ipv6") is not True:
    data["ipv6"] = True
    data.setdefault("fixed-cidr-v6", "fd00::/80")
    print(json.dumps(data, ensure_ascii=False, indent=2))
' "$DOCKER_CONFIG") || return 1
    else
      echo "读取现有 Docker JSON 配置需要 jq 或 python3。" >&2
      return 1
    fi
    if [[ -z "$updated" ]]; then
      echo "Docker 已配置 IPv6 支持"
      return 0
    fi

    echo "更新 Docker 配置以启用 IPv6..."
    $SUDO_CMD cp -p "$DOCKER_CONFIG" "${DOCKER_CONFIG}.backup" || return 1
    stage=$($SUDO_CMD mktemp "${DOCKER_CONFIG}.XXXXXX") || return 1
    if ! $SUDO_CMD cp -p "$DOCKER_CONFIG" "$stage" ||
       ! printf '%s\n' "$updated" | $SUDO_CMD tee "$stage" > /dev/null ||
       ! $SUDO_CMD mv "$stage" "$DOCKER_CONFIG"; then
      $SUDO_CMD rm -f -- "$stage"
      return 1
    fi
  else
    # 创建新的配置文件
    echo "创建 Docker 配置文件..."
    $SUDO_CMD mkdir -p /etc/docker
    echo '{
  "ipv6": true,
  "fixed-cidr-v6": "fd00::/80"
}' | $SUDO_CMD tee "$DOCKER_CONFIG" > /dev/null

  fi

  echo "重启 Docker 服务..."
  if command -v systemctl &> /dev/null; then
    $SUDO_CMD systemctl restart docker || return 1
  elif command -v service &> /dev/null; then
    $SUDO_CMD service docker restart || return 1
  else
    echo "请手动重启 Docker 服务"
  fi
  sleep 5
}

read_menu_choice() {
  local prompt="请输入选择 [0-$1]"
  if [[ -t 0 ]]; then printf '%s：' "$prompt" >&2; fi
  read -r choice || return 1
  if [[ -z "$choice" ]]; then
    printf '\033[31m%s\033[0m\n' "$prompt"
  fi
}

# 管理脚本来自源码分支，部署版本取自当前 Compose 文件。
menu_green=""
menu_reset=""
if [[ -t 1 ]]; then
  menu_green=$'\033[32m'
  menu_reset=$'\033[0m'
fi

menu_item() {
  printf '  %s%-3s%s %s\n' "$menu_green" "$1." "$menu_reset" "$2"
}

show_container_choices() {
  local first=1
  if [[ "$1" == all ]]; then
    menu_item 1 "全部服务"
    first=2
  fi
  menu_item "$first" "前端 (frontend)"
  menu_item "$((first + 1))" "后端 (backend)"
  menu_item "$((first + 2))" "数据库 (mysql)"
  menu_item 0 "返回主菜单（回车返回）"
}

wait_for_menu() {
  [[ -t 0 ]] || return 0
  printf '\n\033[33m按回车返回主菜单：\033[0m' >&2
  read -r _ || exit 0
}

show_panel_status() {
  local names name count=0 label="无法查询" color="" reset=""
  if [[ -f docker-compose.yml ]] && names=$(docker ps \
      --filter "label=com.docker.compose.project.working_dir=$PWD" --format '{{.Label "com.docker.compose.service"}}' 2>/dev/null); then
    while IFS= read -r name; do
      case "$name" in
        frontend|backend|mysql) count=$((count + 1)) ;;
      esac
    done <<< "$names"
    case "$count" in
      3) label="已运行"; color=$'\033[32m' ;;
      0) label="未运行"; color=$'\033[31m' ;;
      *) label="部分运行 ($count/3)"; color=$'\033[33m' ;;
    esac
  fi
  if [[ -t 1 && -n "$color" ]]; then reset=$'\033[0m'; else color=""; fi
  printf '面板容器状态：%s%s%s\n' "$color" "$label" "$reset"
}

# 每行输出分支名及它在选择时对应的提交，下载时使用固定提交。
parse_panel_branches() {
  if command -v jq >/dev/null; then
    jq -r '
      if type != "array" then error("invalid branch list") else .[] end |
      if (.name | type == "string" and length > 0 and (test("[[:cntrl:]]") | not))
         and (.commit.sha | type == "string" and test("^[0-9a-f]{40}$"))
      then [.name, .commit.sha] | join("\t") else error("invalid branch") end'
  elif command -v python3 >/dev/null; then
    python3 -X utf8 -c '
import json, re, sys
branches = json.load(sys.stdin)
if not isinstance(branches, list):
    sys.exit(1)
for item in branches:
    name, sha = item["name"], item["commit"]["sha"]
    if not name or re.search(r"[\x00-\x1f\x7f]", name) or not re.fullmatch("[0-9a-f]{40}", sha):
        sys.exit(1)
    print(name, sha, sep="\t")'
  else
    echo "读取 GitHub 分支需要 jq 或 python3。" >&2
    return 1
  fi
}

list_panel_branches() {
  local page=1 data rows count
  while true; do
    data=$(curl --proto '=https' --proto-redir '=https' -fsSL --connect-timeout 10 --max-time 30 \
      "https://api.github.com/repos/wyusgw/flux-panel/branches?per_page=100&page=$page") || return 1
    [[ -n "$data" ]] || return 1
    rows=$(parse_panel_branches <<< "$data") || return 1
    [[ -n "$rows" ]] || break
    printf '%s\n' "$rows"
    count=$(wc -l <<< "$rows")
    (( count == 100 )) || break
    page=$((page + 1))
  done
}

replace_panel_manager() (
  local branch="$1" sha="$2" command="$installed_panel_command" stage url
  stage=$(mktemp -d "${command%/*}/.flux-panel.XXXXXX") || return 1
  trap 'rm -rf -- "$stage"' EXIT
  url="https://raw.githubusercontent.com/wyusgw/flux-panel/$sha/scripts/flux-panel.sh"
  if ! curl --proto '=https' --proto-redir '=https' -fsSL --connect-timeout 10 --max-time 120 \
      -o "$stage/manager" "$url" ||
     ! grep -Fxq '# Flux Panel manager' "$stage/manager" ||
     ! grep -Fxq 'show_menu() {' "$stage/manager" ||
     ! bash -n "$stage/manager"; then
    echo "无法下载或验证 $branch 分支的管理脚本。" >&2
    return 1
  fi

  if ! grep -Fxq 'resolve_panel_release() {' "$stage/manager"; then
    echo "目标分支的管理脚本尚不支持按分支选择发布版本。" >&2
    return 1
  fi

  # 与 panel_install.sh 一致，保留命令位置和部署目录。
  {
    head -n 1 "$stage/manager" &&
    printf 'panel_script_branch=%q\n' "$branch" &&
    printf 'installed_panel_command=%q\n' "$command" &&
    printf 'cd -- %q || exit 1\n' "$PWD" &&
    tail -n +2 "$stage/manager"
  } > "$stage/FluxPanel" || return 1
  bash -n "$stage/FluxPanel" && chmod 755 "$stage/FluxPanel" &&
    mv -f -- "$stage/FluxPanel" "$command"
)

switch_panel_branch() {
  local choice branch confirm rows sha label index count=0
  local -a names=() commits=()
  if [[ -z "${installed_panel_command:-}" || ! "${BASH_SOURCE[0]}" -ef "$installed_panel_command" ]]; then
    echo "请先通过 panel_install.sh 注册管理命令，再运行 FluxPanel 切换分支。" >&2
    return 0
  fi
  printf '\n当前管理脚本分支：%s\n' "${panel_script_branch:-未知}"
  echo "切换管理脚本及面板更新来源。执行「更新面板」时才会部署该分支的发布版本。"
  echo "正在从 GitHub 获取分支列表..."
  if ! rows=$(list_panel_branches) || [[ -z "$rows" ]]; then
    echo "未能获取有效分支列表，已保留当前分支，请稍后重试。" >&2
    return 0
  fi
  echo "————————————————————"
  while IFS=$'\t' read -r branch sha; do
    names+=("$branch")
    commits+=("$sha")
    count=$((count + 1))
    label="$branch"
    if [[ "$branch" == "${panel_script_branch:-}" ]]; then label+="（当前分支）"; fi
    menu_item "$count" "$label"
  done <<< "$rows"
  echo "————————————————————"
  menu_item 0 "返回主菜单（回车返回）"
  while true; do
    read_menu_choice "$count" || return 0
    [[ -n "$choice" && "$choice" != 0 ]] || return 0
    if [[ "$choice" =~ ^[1-9][0-9]*$ && ${#choice} -le ${#count} ]] && (( choice <= count )); then
      index=$((choice - 1))
      branch=${names[index]}
      break
    fi
    echo "无效选项，请输入 0-$count"
  done
  if [[ "$branch" == "${panel_script_branch:-}" ]]; then
    echo "当前已是 $branch 分支。"
    return 0
  fi
  echo "该分支没有匹配的发布版本时，更新将停止，不会回退到其他分支。"
  read -r -p "确认切换管理脚本及更新来源到 $branch 分支？(y/N): " confirm || return 0
  [[ "$confirm" == [yY] ]] || return 0
  if ! replace_panel_manager "$branch" "${commits[index]}"; then
    echo "切换失败，已保留原管理脚本。" >&2
    return 0
  fi
  echo "已切换到 $branch 分支，正在重新打开管理菜单。"
  exec "$installed_panel_command"
}

show_menu() {
  local divider="————————————————————" source_label="分支" version=""
  if [[ -n "${panel_script_branch:-}" ]]; then
    source_label+=" · $panel_script_branch"
  fi
  if [[ -f docker-compose.yml && -r docker-compose.yml ]]; then
    version=$(sed -nE 's|^[[:space:]]*image:[[:space:]]*[^[:space:]]*/springboot-backend:([[:alnum:]_.-]+)[[:space:]]*$|\1|p' docker-compose.yml) || version=""
  fi
  if [[ "$version" == [0-9]* ]]; then version="v$version"; fi
  printf '\n  %sFluxPanel 面板管理脚本 [fluxpanel: %s] [%s]%s\n' "$menu_green" "${version:-版本未知}" "$source_label" "$menu_reset"
  echo "--- https://github.com/wyusgw/flux-panel ---"
  menu_item 1 "更新面板"
  menu_item 2 "编辑面板端口"
  menu_item 3 "导出备份"
  menu_item 4 "卸载面板"
  echo "$divider"
  menu_item 5 "查看容器状态"
  menu_item 6 "进入容器"
  menu_item 7 "查看容器日志"
  echo "$divider"
  menu_item 8 "启动面板"
  menu_item 9 "停止面板"
  menu_item 10 "重启面板"
  echo "$divider"
  menu_item 11 "切换面板分支"
  menu_item 0 "退出脚本"
  echo
  show_panel_status
  printf '部署目录：%s\n\n' "$PWD"
}

generate_random() {
  LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c16
}

# 从标准输入计算小写十六进制 MD5（Linux 用 md5sum，macOS 用 md5）
md5_hex() {
  if command -v md5sum &> /dev/null; then
    md5sum | awk '{print $1}'
  else
    md5 -q
  fi
}

# 生成首次安装的管理员密码（随机串的 32 位哈希值），并把它的 MD5 写入数据库初始化文件。
# 后端登录校验的就是密码的 MD5。按模式替换，所以重复安装、复用本地 install.sql 时同样生效。
set_initial_admin_password() {
  local install_sql_file="$1"
  local install_sql_tmp="$install_sql_file.admin.$$"

  ADMIN_PASSWORD=$(generate_random | md5_hex)
  local admin_pwd_hash
  admin_pwd_hash=$(printf '%s' "$ADMIN_PASSWORD" | md5_hex)

  sed -E "s/^\(1, 'admin', '[0-9a-f]{32}'/(1, 'admin', '$admin_pwd_hash'/" "$install_sql_file" > "$install_sql_tmp"
  if ! grep -q "^(1, 'admin', '$admin_pwd_hash'" "$install_sql_tmp"; then
    rm -f "$install_sql_tmp"
    echo "生成管理员密码失败：$install_sql_file 中没有找到管理员初始数据"
    return 1
  fi
  mv "$install_sql_tmp" "$install_sql_file"
}

validate_panel_port() {
  local value="$1"
  if [[ ! "$value" =~ ^[1-9][0-9]{0,4}$ ]] || (( value > 65535 )); then
    echo "端口须为 1 至 65535 之间的整数。" >&2
    return 1
  fi
}

get_config_params() {
  read -r -p "面板端口（默认 6366，节点共用）: " FRONTEND_PORT || return 1
  FRONTEND_PORT=${FRONTEND_PORT:-6366}

  DB_NAME=$(generate_random)
  DB_USER=$(generate_random)
  DB_PASSWORD=$(generate_random)
  JWT_SECRET=$(generate_random)
}

# 安装功能
install_panel() (
  configure_downloads || return 1
  echo "开始安装面板..."
  check_docker
  local volumes
  local docker_cli=(docker)
  if [[ $DOCKER_CMD == sudo\ * ]]; then docker_cli=(sudo docker); fi
  volumes=$("${docker_cli[@]}" volume ls --filter name=mysql_data --format '{{.Name}}') || {
    echo "无法检查 Docker 数据卷，请确认 Docker 可用后重试。" >&2
    return 1
  }
  if grep -Fxq mysql_data <<< "$volumes"; then
    echo "检测到已有 mysql_data 数据卷。请恢复原部署的 .env 和 docker-compose.yml，再从原部署目录运行 panel_install.sh。" >&2
    return 1
  fi
  get_config_params || return 1
  validate_panel_port "$FRONTEND_PORT" || return 1

  echo "下载必要文件..."
  DOCKER_COMPOSE_URL=$(get_docker_compose_url)
  echo "选择配置文件：$(basename "$DOCKER_COMPOSE_URL")"
  local stage
  stage=$(mktemp -d ./.panel-install.XXXXXX) || return 1
  trap 'rm -rf -- "$stage"' EXIT
  download_panel_compose "$stage/docker-compose.yml" "$DOCKER_COMPOSE_URL" || return $?
  [[ -s "$stage/docker-compose.yml" ]] || { echo "下载的 Compose 配置为空。" >&2; return 1; }

  local database_dir="database"
  local install_sql_file="$database_dir/install.sql"
  mkdir -p "$database_dir"

  # 兼容旧版本或异常中断留下的同名目录；初始化文件必须是普通文件。
  if [[ -d "$install_sql_file" ]]; then
    if [[ -z "$(find "$install_sql_file" -mindepth 1 -maxdepth 1 -print -quit 2>/dev/null)" ]]; then
      rmdir "$install_sql_file"
    else
      echo "路径冲突：$install_sql_file 是非空目录，请先备份并移除该目录后重试。"
      return 1
    fi
  fi

  download_panel_asset "$INSTALL_SQL_URL" "$stage/install.sql" || return 1
  set_initial_admin_password "$stage/install.sql" || return 1
  echo "文件准备完成"

  # 自动检测并配置 IPv6 支持
  if check_ipv6_support; then
    echo "系统支持 IPv6，自动启用 IPv6 配置..."
    configure_docker_ipv6
  fi

  cat > "$stage/.env" <<EOF
DB_NAME=$DB_NAME
DB_USER=$DB_USER
DB_PASSWORD=$DB_PASSWORD
JWT_SECRET=$JWT_SECRET
FRONTEND_PORT=$FRONTEND_PORT
EOF

  $DOCKER_CMD --project-directory "$PWD" --env-file "$stage/.env" -f "$stage/docker-compose.yml" config -q || return 1
  (umask 077; printf '%s\n' "$ADMIN_PASSWORD" > "$stage/admin-password") || return 1
  mv -- "$stage" .flux-panel-install-pending || return 1
  finish_panel_install
)

finish_panel_install() (
  local pending=.flux-panel-install-pending file
  for file in docker-compose.yml .env; do
    if [[ -f "$pending/$file" ]]; then
      mv -- "$pending/$file" "$file" || return 1
    fi
    [[ -s "$file" ]] || return 1
  done
  if [[ -f "$pending/install.sql" ]]; then
    mv -f -- "$pending/install.sql" database/install.sql || return 1
  fi
  [[ -s database/install.sql ]] || return 1
  echo "启动 docker 服务..."
  $DOCKER_CMD up -d || { echo "启动失败，排除原因后请重新运行 panel_install.sh。" >&2; return 1; }
  local frontend
  frontend=$(sed -n 's/^FRONTEND_PORT=//p' .env)
  echo "部署完成"
  echo "访问地址: http://服务器IP:$frontend"
  echo "管理员账号: admin"
  printf '管理员密码: '
  cat "$pending/admin-password" || return 1
  echo "请立即保存密码；登录后可自行修改"
  rm -f -- "$pending/admin-password" && rmdir -- "$pending"
)

# 更新功能
update_panel() {
  local port legacy_port answer
  port=$(sed -n 's/^FRONTEND_PORT=//p' .env)
  validate_panel_port "$port" || return 1
  if grep -q 'BACKEND_PORT' docker-compose.yml; then
    legacy_port=$(sed -n 's/^BACKEND_PORT=//p' .env)
    echo "更新后仅保留面板端口 $port，原后端端口 ${legacy_port:-未知} 将停止对外服务。"
    echo "请先将直连后端的节点和反向代理改为面板端口 $port，并确认连接正常。"
    read -r -p "已完成迁移，继续更新？[y/N] " answer || return 1
    [[ "$answer" == y || "$answer" == Y ]] || { echo "已取消更新。"; return 0; }
  fi
  configure_downloads || return 1
  echo "开始更新面板..."
  check_docker

  echo "下载最新配置文件..."
  DOCKER_COMPOSE_URL=$(get_docker_compose_url)
  echo "选择配置文件：$(basename "$DOCKER_COMPOSE_URL")"
  local update_sql_file="database/update.sql"
  (
    local stage
    stage=$(mktemp -d ./.panel-update.XXXXXX) || exit 1
    trap 'rm -rf -- "$stage"' EXIT
    cp -p docker-compose.yml "$stage/docker-compose.yml" || exit 1
    download_panel_compose "$stage/docker-compose.yml" "$DOCKER_COMPOSE_URL" || exit 1
    [[ -s "$stage/docker-compose.yml" ]] || { echo "下载的 Compose 配置为空。" >&2; exit 1; }
    local compose_args=(--project-directory "$PWD" --env-file .env -f "$stage/docker-compose.yml")
    $DOCKER_CMD "${compose_args[@]}" config -q || exit 1

    echo "下载数据库更新文件..."
    download_panel_asset "$UPDATE_SQL_URL" "$stage/update.sql" || exit 1
    [[ -s "$stage/update.sql" ]] || { echo "下载的数据库更新文件为空。" >&2; exit 1; }
    mkdir -p database || exit 1
    if [[ -d "$update_sql_file" ]]; then
      rmdir "$update_sql_file" || { echo "请检查路径冲突：$update_sql_file" >&2; exit 1; }
    fi

    # 在停机前发现旧库的重名账号，让管理员仍能在原面板里处理。
    local running_mysql duplicate_ids
    running_mysql=$($DOCKER_CMD ps -q mysql) || exit 1
    if [[ -n "$running_mysql" ]]; then
      duplicate_ids=$($DOCKER_CMD exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -N -B -u "$MYSQL_USER" "$MYSQL_DATABASE"' <<'SQL'
SELECT GROUP_CONCAT(id ORDER BY id) FROM `user` GROUP BY `user` HAVING COUNT(*) > 1;
SQL
      ) || exit 1
      if [[ -n "$duplicate_ids" ]]; then
        printf '请先为以下同名账号设置不同的用户名（每行一组用户 ID）：\n%s\n' "$duplicate_ids" >&2
        exit 1
      fi
    fi

    echo "拉取最新镜像..."
    $DOCKER_CMD "${compose_args[@]}" pull || exit 1
    if grep -q '^BACKEND_PORT=' .env; then
      cp -p .env "$stage/.env" || exit 1
      sed '/^BACKEND_PORT=/d' .env > "$stage/.env" || exit 1
    fi
    echo "下载完成"
    if check_ipv6_support; then
      echo "系统支持 IPv6，自动启用 IPv6 配置..."
      configure_docker_ipv6 || exit 1
    fi

    # 用原 Compose 配置移除原网络，避免新旧网络使用相同子网。保留数据卷。
    echo "停止当前服务..."
    $DOCKER_CMD down || exit 1
    mv -f -- "$stage/update.sql" "$update_sql_file" || exit 1
    mv -f -- "$stage/docker-compose.yml" docker-compose.yml || exit 1
    if [[ -f "$stage/.env" ]]; then
      mv -f -- "$stage/.env" .env || exit 1
    fi
  ) || return $?

  echo "启动数据库，等待结构更新完成后再启动面板..."
  $DOCKER_CMD up -d mysql || return 1

  # 检查数据库容器健康状态
  local mysql_id
  echo "检查数据库服务状态..."
  for i in {1..60}; do
    mysql_id=$($DOCKER_CMD ps -q mysql) || return 1
    if [[ -n "$mysql_id" ]]; then
      DB_HEALTH=$(docker inspect -f '{{.State.Health.Status}}' "$mysql_id" 2>/dev/null || echo "unknown")
      if [[ "$DB_HEALTH" == "healthy" ]]; then
        echo "数据库服务健康检查通过"
        break
      elif [[ "$DB_HEALTH" == "starting" ]]; then
        # 继续等待
        :
      elif [[ "$DB_HEALTH" == "unhealthy" ]]; then
        echo "数据库健康状态：$DB_HEALTH"
      fi
    else
      echo "数据库容器未找到或未运行"
      DB_HEALTH="not_running"
    fi
    if [ $i -eq 60 ]; then
      echo "数据库服务启动超时（60秒）"
      echo "当前状态：$(docker inspect -f '{{.State.Health.Status}}' "$mysql_id" 2>/dev/null || echo '容器不存在')"
      echo "更新终止"
      return 1
    fi
    # 每10秒显示一次进度
    if [ $((i % 10)) -eq 1 ]; then
      echo "等待数据库服务启动... ($i/60) 状态：${DB_HEALTH:-unknown}"
    fi
    sleep 1
  done

  # 从容器环境变量获取数据库信息
  echo "获取数据库配置信息..."

  DB_INFO=$(docker exec "$mysql_id" env | grep -E '^MYSQL_(DATABASE|PASSWORD|USER)=' 2>/dev/null || echo "")
  DB_NAME=$(echo "$DB_INFO" | grep '^MYSQL_DATABASE=' | cut -d'=' -f2-)
  DB_PASSWORD=$(echo "$DB_INFO" | grep '^MYSQL_PASSWORD=' | cut -d'=' -f2-)
  DB_USER=$(echo "$DB_INFO" | grep '^MYSQL_USER=' | cut -d'=' -f2-)

  if [[ -z "$DB_PASSWORD" || -z "$DB_USER" || -z "$DB_NAME" ]]; then
    if [[ -f ".env" ]]; then
      echo "尝试从 .env 文件读取配置..."
      DB_NAME=$(grep '^DB_NAME=' .env | cut -d'=' -f2-)
      DB_PASSWORD=$(grep '^DB_PASSWORD=' .env | cut -d'=' -f2-)
      DB_USER=$(grep '^DB_USER=' .env | cut -d'=' -f2-)
    fi
    if [[ -z "$DB_PASSWORD" || -z "$DB_USER" || -z "$DB_NAME" ]]; then
      echo "数据库配置不完整，更新终止"
      return 1
    fi
  fi

  echo "数据库配置："
  echo "   数据库名: $DB_NAME"
  echo "   用户名: $DB_USER"

  # 执行数据库字段变更
  echo "执行数据库结构更新..."

  # 检查数据库容器
  if [[ "$(docker inspect -f '{{.State.Running}}' "$mysql_id" 2>/dev/null)" != true ]]; then
    echo "数据库容器未运行"
    echo "当前运行的容器："
    docker ps --format "table {{.Names}}\t{{.Image}}\t{{.Status}}"
    echo "数据库结构更新失败，请手动执行 database/update.sql"
    return 1
  fi

  # 执行数据库迁移
  if docker exec -i "$mysql_id" mysql -u "$DB_USER" -p"$DB_PASSWORD" "$DB_NAME" < "$update_sql_file" 2>/dev/null; then
    echo "数据库结构更新完成"
  else
    echo "使用用户密码失败，尝试root密码..."
    if docker exec -i "$mysql_id" mysql -u root -p"$DB_PASSWORD" "$DB_NAME" < "$update_sql_file"; then
      echo "数据库结构更新完成"
    else
      echo "数据库结构更新失败，请手动执行 database/update.sql"
      echo "数据库容器状态: $(docker inspect -f '{{.State.Status}}' "$mysql_id" 2>/dev/null || echo '容器不存在')"
      echo "更新终止"
      return 1
    fi
  fi

  echo "启动更新后的服务..."
  $DOCKER_CMD up -d || return 1

  # 等待服务启动
  echo "等待服务启动..."

  # 检查后端容器健康状态
  echo "检查后端服务状态..."
  for i in {1..90}; do
    if docker ps --format "{{.Names}}" | grep -q "^springboot-backend$"; then
      BACKEND_HEALTH=$(docker inspect -f '{{.State.Health.Status}}' springboot-backend 2>/dev/null || echo "unknown")
      if [[ "$BACKEND_HEALTH" == "healthy" ]]; then
        echo "后端服务健康检查通过"
        break
      elif [[ "$BACKEND_HEALTH" == "starting" ]]; then
        # 继续等待
        :
      elif [[ "$BACKEND_HEALTH" == "unhealthy" ]]; then
        echo "后端健康状态：$BACKEND_HEALTH"
      fi
    else
      echo "后端容器未找到或未运行"
      BACKEND_HEALTH="not_running"
    fi
    if [ $i -eq 90 ]; then
      echo "后端服务启动超时（90秒）"
      echo "当前状态：$(docker inspect -f '{{.State.Health.Status}}' springboot-backend 2>/dev/null || echo '容器不存在')"
      echo "更新终止"
      return 1
    fi
    # 每15秒显示一次进度
    if [ $((i % 15)) -eq 1 ]; then
      echo "等待后端服务启动... ($i/90) 状态：${BACKEND_HEALTH:-unknown}"
    fi
    sleep 1
  done

  echo "更新完成"
}

# 导出数据库备份
export_migration_sql() (
  echo "开始导出数据库备份..."

  # 获取数据库配置信息
  echo "获取数据库配置信息..."

  # 先检查后端容器是否在运行
  if ! docker ps --format "{{.Names}}" | grep -q "^springboot-backend$"; then
    echo "后端容器未运行，尝试从 .env 文件读取配置..."

    # 从 .env 文件读取配置
    if [[ -f ".env" ]]; then
      DB_NAME=$(grep "^DB_NAME=" .env | cut -d'=' -f2- 2>/dev/null)
      DB_PASSWORD=$(grep "^DB_PASSWORD=" .env | cut -d'=' -f2- 2>/dev/null)
      DB_USER=$(grep "^DB_USER=" .env | cut -d'=' -f2- 2>/dev/null)

      if [[ -n "$DB_NAME" && -n "$DB_PASSWORD" && -n "$DB_USER" ]]; then
        echo "从 .env 文件读取数据库配置成功"
      else
        echo ".env 文件中的数据库配置不完整"
        return 1
      fi
    else
      echo "未找到 .env 文件"
      return 1
    fi
  else
    # 从容器环境变量获取数据库信息
    DB_INFO=$(docker exec springboot-backend env | grep "^DB_" 2>/dev/null || echo "")

    if [[ -n "$DB_INFO" ]]; then
      DB_NAME=$(printf '%s\n' "$DB_INFO" | grep "^DB_NAME=" | cut -d'=' -f2-)
      DB_PASSWORD=$(printf '%s\n' "$DB_INFO" | grep "^DB_PASSWORD=" | cut -d'=' -f2-)
      DB_USER=$(printf '%s\n' "$DB_INFO" | grep "^DB_USER=" | cut -d'=' -f2-)

      echo "从容器环境变量读取数据库配置成功"
    else
      echo "无法从容器获取数据库配置，尝试从 .env 文件读取..."

      if [[ -f ".env" ]]; then
        DB_NAME=$(grep "^DB_NAME=" .env | cut -d'=' -f2- 2>/dev/null)
        DB_PASSWORD=$(grep "^DB_PASSWORD=" .env | cut -d'=' -f2- 2>/dev/null)
        DB_USER=$(grep "^DB_USER=" .env | cut -d'=' -f2- 2>/dev/null)

        if [[ -n "$DB_NAME" && -n "$DB_PASSWORD" && -n "$DB_USER" ]]; then
          echo "从 .env 文件读取数据库配置成功"
        else
          echo ".env 文件中的数据库配置不完整"
          return 1
        fi
      else
        echo "未找到 .env 文件"
        return 1
      fi
    fi
  fi

  # 检查必要的数据库配置
  if [[ -z "$DB_PASSWORD" || -z "$DB_USER" || -z "$DB_NAME" ]]; then
    echo "数据库配置不完整（缺少必要参数）"
    return 1
  fi

  echo "数据库配置："
  echo "   数据库名: $DB_NAME"
  echo "   用户名: $DB_USER"

  # 检查数据库容器是否运行
  local mysql_id
  check_docker existing || return 1
  mysql_id=$($DOCKER_CMD ps -q mysql) || return 1
  if [[ -z "$mysql_id" ]]; then
    echo "数据库容器未运行，无法导出数据"
    echo "当前运行的容器："
    docker ps --format "table {{.Names}}\t{{.Image}}\t{{.Status}}"
    return 1
  fi

  local stage prefix sql_file suffix=0
  stage=$(mktemp ./.panel-backup.XXXXXX) || return 1
  trap 'rm -f -- "$stage"' EXIT
  prefix="database_backup_$(date +%Y%m%d_%H%M%S)"

  echo "正在导出数据库..."
  if ! docker exec "$mysql_id" mysqldump -u "$DB_USER" -p"$DB_PASSWORD" --single-transaction --routines --triggers "$DB_NAME" > "$stage" 2>/dev/null; then
    echo "使用用户密码失败，尝试root密码..."
    if ! docker exec "$mysql_id" mysqldump -u root -p"$DB_PASSWORD" --single-transaction --routines --triggers "$DB_NAME" > "$stage" 2>/dev/null; then
      echo "数据库导出失败"
      return 1
    fi
  fi
  [[ -s "$stage" ]] || { echo "导出的文件为空"; return 1; }

  # ln 原子发布完整备份；并发导出时只有一个进程能取得同一文件名。
  sql_file="$prefix.sql"
  while [[ -e "$sql_file" || -L "$sql_file" ]] || ! ln "$stage" "$sql_file" 2>/dev/null; do
    if [[ ! -e "$sql_file" && ! -L "$sql_file" ]]; then
      echo "无法保存备份：$sql_file" >&2
      return 1
    fi
    suffix=$((suffix + 1))
    sql_file="${prefix}_${suffix}.sql"
  done
  echo "数据库导出成功"
  echo "文件位置: $PWD/$sql_file"
  echo "文件大小: $(du -h "$sql_file" | cut -f1)"
)


# Compose V2 在展开的配置中输出项目名。V1 通过同一部署目录读取
# COMPOSE_PROJECT_NAME（含 .env），未设置时使用规范化后的目录名。
panel_compose_project() {
  local config project probe directory
  config=$($DOCKER_CMD config) || return 1
  project=$(awk '/^name: / {print $2; exit}' <<< "$config")
  if [[ -z "$project" ]]; then
    directory=${PWD##*/}
    directory=$(printf '%s' "$directory" | tr '[:upper:]' '[:lower:]' | tr -cd 'a-z0-9_-' | sed 's/^[-_]*//')
    probe=$(printf '%s\n' 'version: "2"' 'services:' '  probe:' \
      "    image: project-\${COMPOSE_PROJECT_NAME:-$directory}" |
      $DOCKER_CMD --project-directory "$PWD" -f - config) || return 1
    project=$(awk '/^    image: project-/ {sub(/^    image: project-/, ""); print; exit}' <<< "$probe")
  fi
  # YAML 可能为数字或布尔值形式的名称加引号。
  project=${project#\"}; project=${project%\"}
  project=${project#\'}; project=${project%\'}
  [[ "$project" =~ ^[a-z0-9][a-z0-9_-]*$ ]] || { echo "无法确认 Compose 项目名称。" >&2; return 1; }
  printf '%s\n' "$project"
}

# 卸载功能
uninstall_panel() {
  local confirm="" marker=".flux-panel-uninstall-pending" project backup
  local found_backup=false
  read -r -p "卸载面板并删除容器、数据卷、配置及 FluxPanel 命令和别名？卸载不会自动备份数据库。(y/N): " confirm || return 0
  if [[ "$confirm" != [yY] ]]; then
    echo "取消卸载"
    return 0
  fi

  local remaining project_filter
  if [[ -f docker-compose.yml && -f .env ]]; then
    check_docker existing || return 1
    project=$(panel_compose_project) || return 1
    $DOCKER_CMD down --rmi all --volumes --remove-orphans || return 1
  elif [[ -f "$marker" ]] && IFS= read -r project < "$marker" && [[ "$project" =~ ^[a-z0-9][a-z0-9_-]*$ ]]; then
    echo "继续检查 Compose 项目 $project 的卸载状态。"
  else
    echo "卸载记录缺少有效的项目名，请恢复原 docker-compose.yml 和 .env 后重试。" >&2
    return 1
  fi

  project_filter="label=com.docker.compose.project=$project"
  remaining=$(docker volume ls --filter "$project_filter" --format '{{.Name}}') || return 1
  if [[ -n "$remaining" ]]; then
    printf '面板数据卷仍存在，请检查占用后重试：\n%s\n' "$remaining" >&2
    return 1
  fi
  remaining=$(docker ps -a --filter "$project_filter" --format '{{.Names}}') || return 1
  if [[ -n "$remaining" ]]; then
    printf '面板容器仍存在，卸载中止：\n%s\n' "$remaining" >&2
    return 1
  fi
  remaining=$(docker network ls --filter "$project_filter" --format '{{.Name}}') || return 1
  if [[ -n "$remaining" ]]; then
    printf '面板网络仍存在，请检查占用后重试：\n%s\n' "$remaining" >&2
    return 1
  fi

  if [[ -f docker-compose.yml && -f .env ]]; then
    # 旧版使用空目录作标记。删除配置前记录项目名，供中断后复查。
    if [[ -d "$marker" ]]; then
      rmdir -- "$marker" || return 1
    fi
    printf '%s\n' "$project" > "$marker" || return 1
  fi
  rm -f -- docker-compose.yml .env database/install.sql database/update.sql || return 1
  if [[ -d database && -z "$(ls -A database)" ]]; then
    rmdir database || return 1
  fi
  # 安装入口固定命令位置；直接从源码运行时保留源码。
  if [[ -n "${installed_panel_command:-}" && "${BASH_SOURCE[0]}" -ef "$installed_panel_command" ]]; then
    local alias_path
    for alias_path in "${installed_panel_command%/*}"/{fluxpanel,FLUXPANEL}; do
      if [[ -L "$alias_path" && "$(readlink "$alias_path")" == FluxPanel ]]; then
        rm -- "$alias_path" || return 1
      fi
    done
    rm -- "$installed_panel_command" || return 1
  fi
  rm -- "$marker" || return 1
  echo "面板卸载完成。"
  for backup in database_backup_*.sql; do
    if [[ -f "$backup" && -s "$backup" ]]; then
      printf '部署目录中已有的 SQL 备份文件：%s\n' "$PWD/$backup"
      found_backup=true
    fi
  done
  if [[ "$found_backup" == false ]]; then
    echo "部署目录中未找到非空的 database_backup_*.sql 文件。"
  fi
}

control_panel_containers() {
  local label target choice service=""
  local -a action
  case "$1" in
    8) action=(up -d); label="启动" ;;
    9) action=(stop); label="停止" ;;
    10) action=(restart); label="重启" ;;
  esac
  echo "请选择要${label}的容器："
  while true; do
    show_container_choices all
    read_menu_choice 4 || return 0
    case "$choice" in
      1) target="全部服务"; break ;;
      2) target="前端"; service=frontend; break ;;
      3) target="后端"; service=backend; break ;;
      4) target="数据库"; service=mysql; break ;;
      0|5|"") return 0 ;;
      *) echo "无效选项，请输入 0-4" ;;
    esac
  done
  check_docker existing || return 1
  if [[ -n "$service" ]]; then
    if [[ "$1" == 8 ]]; then
      action+=(--no-deps)
    fi
    action+=("$service")
  fi
  if $DOCKER_CMD "${action[@]}"; then
    echo "${target}：${label}命令执行完成。"
    wait_for_menu
  else
    echo "${target}：${label}失败，可通过选项 5 查看状态或选项 7 查看日志。" >&2
    return 1
  fi
}

enter_panel_container() {
  local choice service
  while true; do
    show_container_choices single
    read_menu_choice 3 || return 0
    case "$choice" in
      1) service=frontend ;;
      2) service=backend ;;
      3) service=mysql ;;
      0|4|"") return 0 ;;
      *) echo "无效选项，请输入 0-3"; continue ;;
    esac
    echo "正在进入 $service 容器，输入 exit 返回主菜单。"
    $DOCKER_CMD exec "$service" sh
    return $?
  done
}

view_panel_logs() {
  local choice lines ids id
  local -a services=() options=(--timestamps)
  while true; do
    show_container_choices all
    read_menu_choice 4 || return 0
    case "$choice" in
      1) break ;;
      2) services=(frontend); break ;;
      3) services=(backend); break ;;
      4) services=(mysql); break ;;
      0|5|"") return 0 ;;
      *) echo "无效选项，请输入 0-4" ;;
    esac
  done
  while true; do
    menu_item 1 "最近 24 小时"
    menu_item 2 "完整日志"
    menu_item 3 "最后 N 行（每个容器）"
    menu_item 0 "返回主菜单（回车返回）"
    read_menu_choice 3 || return 0
    case "$choice" in
      1)
        # 旧版 docker-compose logs 无时间筛选；通过项目容器 ID 使用 Docker 的时间筛选。
        ids=$($DOCKER_CMD ps -a -q "${services[@]}") || return 1
        if [[ -z "$ids" ]]; then
          echo "当前选择没有容器。"
          wait_for_menu
          return 0
        fi
        while IFS= read -r id; do
          docker inspect --format '{{.Name}}' "$id" || return 1
          docker logs --timestamps --since 24h "$id" || return 1
        done <<< "$ids"
        wait_for_menu
        return 0
        ;;
      2) break ;;
      3)
        while true; do
          read -r -p "请输入行数[1-10000]:" lines || return 0
          [[ -n "$lines" ]] || return 0
          if [[ "$lines" =~ ^[1-9][0-9]{0,4}$ ]] && (( lines <= 10000 )); then
            options+=(--tail "$lines")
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
  $DOCKER_CMD logs "${options[@]}" "${services[@]}" || return 1
  wait_for_menu
}

edit_panel_port() (
  check_docker
  local frontend value stage
  if grep -q 'BACKEND_PORT' docker-compose.yml; then
    echo "当前为双端口部署，请先通过菜单 1 更新面板并迁移节点。" >&2
    return 1
  fi
  frontend=$(sed -n 's/^FRONTEND_PORT=//p' .env)
  [[ -n "$frontend" ]] || { echo ".env 缺少面板端口配置。" >&2; return 1; }
  read -r -p "面板端口（节点共用）[$frontend]: " value || return 1
  frontend=${value:-$frontend}
  validate_panel_port "$frontend" || return 1
  stage=$(mktemp -d ./.panel-ports.XXXXXX) || return 1
  trap 'rm -rf -- "$stage"' EXIT
  cp -p .env "$stage/original" || return 1
  sed -e "s/^FRONTEND_PORT=.*/FRONTEND_PORT=$frontend/" -e '/^BACKEND_PORT=/d' "$stage/original" > "$stage/edited" || return 1
  if cmp -s "$stage/original" "$stage/edited"; then
    echo "端口未修改。"
    return 0
  fi
  chmod 600 "$stage/edited"
  $DOCKER_CMD --env-file "$stage/edited" config -q
  mv "$stage/edited" .env
  if ! $DOCKER_CMD up -d; then
    mv "$stage/original" .env
    echo "应用端口失败，已恢复原配置，正在恢复服务。" >&2
    $DOCKER_CMD up -d
    return 1
  fi
  echo "面板端口已更新为 $frontend，请同步修改直连节点地址和反向代理配置。"
)

if [[ ${1:-} == install ]]; then
  if [[ -d .flux-panel-install-pending ]]; then
    check_docker
    finish_panel_install
  else
    install_panel
  fi
  exit
fi

while true; do
  show_menu
  read_menu_choice 11 || exit 0
  case "$choice" in
    0|"") exit 0 ;;
    11) switch_panel_branch ;;
    1|2|3|4|5|6|7|8|9|10)
      if [[ ! -f docker-compose.yml || ! -f .env ]] && [[ "$choice" != 4 || ! -e .flux-panel-uninstall-pending ]]; then
        echo "部署目录缺少 docker-compose.yml 或 .env：$PWD" >&2
        case "$choice" in 8|9|10) continue ;; esac
        exit 1
      fi
      case "$choice" in
        1) update_panel ;;
        2) edit_panel_port ;;
        3) export_migration_sql ;;
        4) uninstall_panel ;;
        5)
          if check_docker existing; then
            $DOCKER_CMD ps -a || echo "读取容器状态失败。" >&2
            wait_for_menu
          fi
          continue
          ;;
        6)
          if check_docker existing; then
            enter_panel_container || echo "容器会话已结束（非零退出状态），可通过选项 5 查看运行状态。" >&2
          fi
          continue
          ;;
        7)
          if check_docker existing; then
            view_panel_logs || echo "读取容器日志失败。" >&2
          fi
          continue
          ;;
        8|9|10)
          control_panel_containers "$choice" || wait_for_menu
          continue
          ;;
      esac
      exit
      ;;
    *) echo "无效选项，请输入 0-11" ;;
  esac
done
