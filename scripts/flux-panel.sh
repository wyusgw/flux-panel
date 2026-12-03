#!/bin/bash
# Flux Panel manager
set -e

# 解决 macOS 下 tr 可能出现的非法字节序列问题
export LANG=en_US.UTF-8
export LC_ALL=C



# 全局下载地址配置
DOCKER_COMPOSEV4_URL="https://github.com/wyusgw/flux-panel/releases/latest/download/docker-compose-v4.yml"
DOCKER_COMPOSEV6_URL="https://github.com/wyusgw/flux-panel/releases/latest/download/docker-compose-v6.yml"
INSTALL_SQL_URL="https://github.com/wyusgw/flux-panel/releases/latest/download/install.sql"
UPDATE_SQL_URL="https://github.com/wyusgw/flux-panel/releases/latest/download/update.sql"

configure_downloads() {
  COUNTRY=$(curl -fsS --max-time 5 https://ipinfo.io/country || true)
  if [ "$COUNTRY" = "CN" ]; then
      # 拼接 URL
      DOCKER_COMPOSEV4_URL="https://ghfast.top/${DOCKER_COMPOSEV4_URL}"
      DOCKER_COMPOSEV6_URL="https://ghfast.top/${DOCKER_COMPOSEV6_URL}"
      INSTALL_SQL_URL="https://ghfast.top/${INSTALL_SQL_URL}"
      UPDATE_SQL_URL="https://ghfast.top/${UPDATE_SQL_URL}"
  fi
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

# 显示菜单
show_menu() {
  echo "==============================================="
  echo "          面板管理脚本"
  echo "==============================================="
  echo "请选择操作："
  echo "部署目录：$PWD"
  echo "1. 更新面板"
  echo "2. 编辑面板端口"
  echo "3. 导出备份"
  echo "4. 卸载面板"
  echo "5. 查看容器状态"
  echo "6. 进入容器"
  echo "7. 查看容器日志"
  echo "8. 启动面板"
  echo "9. 停止面板"
  echo "10. 重启面板"
  echo "11. 退出"
  echo "==============================================="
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

# 获取用户输入的配置参数
get_config_params() {
  echo "请输入配置参数："



  read -p "前端端口（默认 6366）: " FRONTEND_PORT
  FRONTEND_PORT=${FRONTEND_PORT:-6366}

  read -p "后端端口（默认 6365）: " BACKEND_PORT
  BACKEND_PORT=${BACKEND_PORT:-6365}

  DB_NAME=$(generate_random)
  DB_USER=$(generate_random)
  DB_PASSWORD=$(generate_random)
  JWT_SECRET=$(generate_random)
}

# 安装功能
install_panel() (
  configure_downloads
  echo "开始安装面板..."
  check_docker
  get_config_params

  echo "下载必要文件..."
  DOCKER_COMPOSE_URL=$(get_docker_compose_url)
  echo "选择配置文件：$(basename "$DOCKER_COMPOSE_URL")"
  local stage
  stage=$(mktemp -d ./.panel-install.XXXXXX) || return 1
  trap 'rm -rf -- "$stage"' EXIT
  curl -fL -o "$stage/docker-compose.yml" "$DOCKER_COMPOSE_URL" || return $?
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

  # 检查数据库初始化文件是否已存在
  if [[ -f "$install_sql_file" ]]; then
    echo "跳过下载: $install_sql_file (使用当前位置的文件)"
  else
    echo "下载数据库初始化文件..."
    local install_sql_tmp="$database_dir/.install.sql.download.$$"
    if ! curl -fL -o "$install_sql_tmp" "$INSTALL_SQL_URL"; then
      rm -f "$install_sql_tmp"
      echo "数据库初始化文件下载失败"
      return 1
    fi
    mv "$install_sql_tmp" "$install_sql_file"
  fi
  set_initial_admin_password "$install_sql_file" || return 1
  echo "文件准备完成"

  # 自动检测并配置 IPv6 支持
  if check_ipv6_support; then
    echo "系统支持 IPv6，自动启用 IPv6 配置..."
    configure_docker_ipv6
  fi

  # 数据卷已存在时 MySQL 不会重新执行初始化文件，新生成的密码不会生效
  local db_volume_exists=false
  if docker volume inspect mysql_data &> /dev/null; then
    db_volume_exists=true
  fi

  cat > "$stage/.env" <<EOF
DB_NAME=$DB_NAME
DB_USER=$DB_USER
DB_PASSWORD=$DB_PASSWORD
JWT_SECRET=$JWT_SECRET
FRONTEND_PORT=$FRONTEND_PORT
BACKEND_PORT=$BACKEND_PORT
EOF

  $DOCKER_CMD --project-directory "$PWD" --env-file "$stage/.env" -f "$stage/docker-compose.yml" config -q || return 1
  mv -- "$stage/docker-compose.yml" docker-compose.yml || return 1
  mv -- "$stage/.env" .env || return 1

  echo "启动 docker 服务..."
  $DOCKER_CMD up -d

  echo "部署完成"
  echo "访问地址: http://服务器IP:$FRONTEND_PORT"
  echo "部署完成后请阅读下使用文档，求求了啊，不要上去就是一顿操作"
  if [[ "$db_volume_exists" == "true" ]]; then
    echo "检测到已有数据卷 mysql_data，数据库没有重新初始化，管理员账号密码保持不变"
  else
    echo "管理员账号: admin"
    echo "管理员密码: $ADMIN_PASSWORD"
    echo "密码只显示这一次，请立即保存；登录后可自行修改"
  fi


)

# 更新功能
update_panel() {
  configure_downloads
  echo "开始更新面板..."
  check_docker

  echo "下载最新配置文件..."
  DOCKER_COMPOSE_URL=$(get_docker_compose_url)
  echo "选择配置文件：$(basename "$DOCKER_COMPOSE_URL")"
  (
    local stage
    stage=$(mktemp ./.panel-compose.XXXXXX) || exit 1
    trap 'rm -f -- "$stage"' EXIT
    cp -p docker-compose.yml "$stage" || exit 1
    curl -fL -o "$stage" "$DOCKER_COMPOSE_URL" || exit $?
    [[ -s "$stage" ]] && $DOCKER_CMD -f "$stage" config -q || exit 1
    mv -f -- "$stage" docker-compose.yml
  ) || return $?
  echo "下载完成"

  # 自动检测并配置 IPv6 支持
  if check_ipv6_support; then
    echo "系统支持 IPv6，自动启用 IPv6 配置..."
    configure_docker_ipv6
  fi

  echo "停止当前服务..."
  $DOCKER_CMD down || return 1

  echo "拉取最新镜像..."
  $DOCKER_CMD pull || return 1

  echo "启动数据库，等待结构更新完成后再启动面板..."
  $DOCKER_CMD up -d mysql || return 1

  # 检查数据库容器健康状态
  echo "检查数据库服务状态..."
  for i in {1..60}; do
    if docker ps --format "{{.Names}}" | grep -q "^gost-mysql$"; then
      DB_HEALTH=$(docker inspect -f '{{.State.Health.Status}}' gost-mysql 2>/dev/null || echo "unknown")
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
      echo "当前状态：$(docker inspect -f '{{.State.Health.Status}}' gost-mysql 2>/dev/null || echo '容器不存在')"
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

  DB_INFO=$(docker exec gost-mysql env | grep -E '^MYSQL_(DATABASE|PASSWORD|USER)=' 2>/dev/null || echo "")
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

  # 所有資料庫結構更新集中於 database/update.sql。每次更新都重新下載覆蓋本地文件——
  # 之前是"本地已存在就跳过下载"，导致只有第一次更新会真正拉取迁移文件，后续每次
  # "更新面板"其实都在用第一次下载的旧版本重跑，新加的迁移语句永远不会被执行到。
  local update_sql_file="database/update.sql"
  mkdir -p database
  if [[ -d "$update_sql_file" ]]; then
    if [[ -z "$(find "$update_sql_file" -mindepth 1 -maxdepth 1 -print -quit 2>/dev/null)" ]]; then
      rmdir "$update_sql_file"
    else
      echo "路径冲突：$update_sql_file 是非空目录，请先备份并移除该目录后重试。"
      return 1
    fi
  fi
  echo "下載資料庫更新檔..."
  local update_sql_tmp="database/.update.sql.download.$$"
  if ! curl -fL -o "$update_sql_tmp" "$UPDATE_SQL_URL"; then
    rm -f "$update_sql_tmp"
    if [[ -f "$update_sql_file" ]]; then
      echo "下載資料庫更新檔失敗，將使用本地已存在的 $update_sql_file 繼續（可能不是最新版本）"
    else
      echo "找不到且無法下載資料庫更新檔：$update_sql_file"
      echo "更新終止"
      return 1
    fi
  else
    mv "$update_sql_tmp" "$update_sql_file"
  fi

  # 检查数据库容器
  if ! docker ps --format "{{.Names}}" | grep -q "^gost-mysql$"; then
    echo "数据库容器 gost-mysql 未运行"
    echo "当前运行的容器："
    docker ps --format "table {{.Names}}\t{{.Image}}\t{{.Status}}"
    echo "数据库结构更新失败，请手动执行 database/update.sql"
    return 1
  fi

  # 执行数据库迁移
  if docker exec -i gost-mysql mysql -u "$DB_USER" -p"$DB_PASSWORD" "$DB_NAME" < "$update_sql_file" 2>/dev/null; then
    echo "数据库结构更新完成"
  else
    echo "使用用户密码失败，尝试root密码..."
    if docker exec -i gost-mysql mysql -u root -p"$DB_PASSWORD" "$DB_NAME" < "$update_sql_file" 2>/dev/null; then
      echo "数据库结构更新完成"
    else
      echo "数据库结构更新失败，请手动执行 database/update.sql"
      echo "数据库容器状态: $(docker inspect -f '{{.State.Status}}' gost-mysql 2>/dev/null || echo '容器不存在')"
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
  if ! docker ps --format "{{.Names}}" | grep -q "^gost-mysql$"; then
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
  if ! docker exec gost-mysql mysqldump -u "$DB_USER" -p"$DB_PASSWORD" --single-transaction --routines --triggers "$DB_NAME" > "$stage" 2>/dev/null; then
    echo "使用用户密码失败，尝试root密码..."
    if ! docker exec gost-mysql mysqldump -u root -p"$DB_PASSWORD" --single-transaction --routines --triggers "$DB_NAME" > "$stage" 2>/dev/null; then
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
  read -r -p "卸载面板并删除容器、数据卷、配置及 flux-panel 命令？卸载不会自动备份数据库。(y/N): " confirm || return 0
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
    printf '%s\n' '1. 全部服务' '2. 前端 (frontend)' '3. 后端 (backend)' '4. 数据库 (mysql)' '5. 返回主菜单'
    read -r -p "请输入选项[1-5]:" choice || return 0
    case "$choice" in
      1) target="全部服务"; break ;;
      2) target="前端"; service=frontend; break ;;
      3) target="后端"; service=backend; break ;;
      4) target="数据库"; service=mysql; break ;;
      5|"") return 0 ;;
      *) echo "无效选项，请输入 1-5" ;;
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
  else
    echo "${target}：${label}失败，可通过选项 5 查看状态或选项 7 查看日志。" >&2
    return 1
  fi
}

enter_panel_container() {
  local choice service
  while true; do
    printf '%s\n' '1. 前端 (frontend)' '2. 后端 (backend)' '3. 数据库 (mysql)' '4. 返回主菜单'
    read -r -p "请输入选项[1-4]:" choice || return 0
    case "$choice" in
      1) service=frontend ;;
      2) service=backend ;;
      3) service=mysql ;;
      4|"") return 0 ;;
      *) echo "无效选项，请输入 1-4"; continue ;;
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
    printf '%s\n' '1. 全部服务' '2. 前端 (frontend)' '3. 后端 (backend)' '4. 数据库 (mysql)' '5. 返回主菜单'
    read -r -p "请输入选项[1-5]:" choice || return 0
    case "$choice" in
      1) break ;;
      2) services=(frontend); break ;;
      3) services=(backend); break ;;
      4) services=(mysql); break ;;
      5|"") return 0 ;;
      *) echo "无效选项，请输入 1-5" ;;
    esac
  done
  while true; do
    printf '%s\n' '1. 最近 24 小时' '2. 完整日志' '3. 最后 N 行（每个容器）' '4. 返回主菜单'
    read -r -p "请输入选项[1-4]:" choice || return 0
    case "$choice" in
      1)
        # 旧版 docker-compose logs 无时间筛选；通过项目容器 ID 使用 Docker 的时间筛选。
        ids=$($DOCKER_CMD ps -a -q "${services[@]}") || return 1
        if [[ -z "$ids" ]]; then
          echo "当前选择没有容器。"
          return 0
        fi
        while IFS= read -r id; do
          docker inspect --format '{{.Name}}' "$id" || return 1
          docker logs --timestamps --since 24h "$id" || return 1
        done <<< "$ids"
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
      4|"") return 0 ;;
      *) echo "无效选项，请输入 1-4" ;;
    esac
  done
  $DOCKER_CMD logs "${options[@]}" "${services[@]}"
}

edit_panel_ports() (
  check_docker
  local frontend backend value
  frontend=$(sed -n 's/^FRONTEND_PORT=//p' .env)
  backend=$(sed -n 's/^BACKEND_PORT=//p' .env)
  [[ -n "$frontend" && -n "$backend" ]] || { echo ".env 缺少面板端口配置。" >&2; return 1; }
  read -r -p "前端端口 [$frontend]: " value || return 1
  frontend=${value:-$frontend}
  read -r -p "后端端口 [$backend]: " value || return 1
  backend=${value:-$backend}
  for value in "$frontend" "$backend"; do
    if [[ ! "$value" =~ ^[1-9][0-9]{0,4}$ ]] || (( value > 65535 )); then
      echo "端口须为 1 至 65535 之间的整数。" >&2
      return 1
    fi
  done
  [[ "$frontend" != "$backend" ]] || { echo "前后端端口不能相同。" >&2; return 1; }
  local stage
  stage=$(mktemp -d ./.panel-ports.XXXXXX)
  trap 'rm -rf -- "$stage"' EXIT
  cp -p .env "$stage/original"
  sed -e "s/^FRONTEND_PORT=.*/FRONTEND_PORT=$frontend/" -e "s/^BACKEND_PORT=.*/BACKEND_PORT=$backend/" "$stage/original" > "$stage/edited"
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
  echo "面板端口已更新。"
)

if [[ ${1:-} == install ]]; then
  install_panel
  exit
fi

while true; do
  show_menu
  read -r -p "请输入选项[1-11]:" choice || exit 0
  case "$choice" in
    11|"") exit 0 ;;
    1|2|3|4|5|6|7|8|9|10)
      if [[ ! -f docker-compose.yml || ! -f .env ]] && [[ "$choice" != 4 || ! -e .flux-panel-uninstall-pending ]]; then
        echo "部署目录缺少 docker-compose.yml 或 .env：$PWD" >&2
        case "$choice" in 8|9|10) continue ;; esac
        exit 1
      fi
      case "$choice" in
        1) update_panel ;;
        2) edit_panel_ports ;;
        3) export_migration_sql ;;
        4) uninstall_panel ;;
        5)
          if check_docker existing; then
            $DOCKER_CMD ps -a || echo "读取容器状态失败。" >&2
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
          control_panel_containers "$choice" || continue
          continue
          ;;
      esac
      exit
      ;;
    *) echo "无效选项，请输入 1-11" ;;
  esac
done
