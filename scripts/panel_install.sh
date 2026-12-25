#!/bin/bash
set -e

branch=${FLUX_PANEL_BRANCH:-main}
case "$branch" in main|beta) ;; *) echo "不支持的面板脚本分支" >&2; exit 1 ;; esac
url="https://raw.githubusercontent.com/wyusgw/flux-panel/refs/heads/$branch/scripts/flux-panel.sh"

deployment=$(pwd -P)
existing=false
if [[ -d .flux-panel-install-pending ]]; then
  echo "继续上次未完成的面板安装。"
elif [[ -e docker-compose.yml || -e .env ]]; then
  if [[ -f docker-compose.yml && -f .env ]] && grep -Eq '^[[:space:]]*container_name: springboot-backend[[:space:]]*$' docker-compose.yml &&
      grep -Eq '^[[:space:]]*container_name: vite-frontend[[:space:]]*$' docker-compose.yml &&
      grep -q '^FRONTEND_PORT=' .env; then
    existing=true
  else
    echo "当前目录已有其他配置或面板文件不完整，请检查部署目录：$deployment" >&2
    exit 1
  fi
fi

if (( EUID == 0 )); then
  bin_dir=/usr/local/bin
else
  bin_dir="$HOME/.local/bin"
fi
mkdir -p -- "$bin_dir"
command_path="$bin_dir/FluxPanel"
[[ ! -d "$command_path" ]] || { echo "管理命令路径已被目录占用。" >&2; exit 1; }
stage=$(mktemp -d "$bin_dir/.flux-panel.XXXXXX")
trap 'rm -rf -- "$stage"' EXIT
download_manager() {
  local candidate
  for candidate in "$url" "https://ghfast.top/$url"; do
    if curl --proto '=https' --proto-redir '=https' -fsSL --connect-timeout 10 --max-time 120 -o "$stage/manager" "$candidate" &&
       grep -Fxq '# Flux Panel manager' "$stage/manager" && bash -n "$stage/manager"; then
      return 0
    fi
  done
  echo "无法下载有效的面板管理脚本。" >&2
  return 1
}
download_manager
# 固定 Compose 工作目录，避免从其他目录调用时创建不同的项目。
{
  head -n 1 "$stage/manager"
  printf 'panel_script_branch=%q\n' "$branch"
  printf 'installed_panel_command=%q\n' "$command_path"
  printf 'cd -- %q || exit 1\n' "$deployment"
  tail -n +2 "$stage/manager"
} > "$stage/FluxPanel"
chmod 755 "$stage/FluxPanel"
# 在区分大小写的文件系统上注册别名，不覆盖其他程序。
aliases=()
for name in fluxpanel FLUXPANEL; do
  [[ ! -e "$stage/$name" ]] || continue
  alias_path="$bin_dir/$name"
  if [[ -L "$alias_path" && "$(readlink "$alias_path")" == FluxPanel ]]; then
    continue
  fi
  if [[ -e "$alias_path" || -L "$alias_path" ]]; then
    echo "命令路径已被占用，未覆盖：$alias_path" >&2
    continue
  fi
  aliases+=("$alias_path")
done
if [[ "$existing" == false ]]; then
  "$stage/FluxPanel" install
else
  echo "已识别当前目录的面板部署，直接注册管理命令。"
fi
mv -f -- "$stage/FluxPanel" "$command_path"
for alias_path in "${aliases[@]}"; do
  ln -s FluxPanel "$alias_path"
done
echo "管理命令已安装：$command_path"
case ":$PATH:" in
  *":$bin_dir:"*)
    commands=FluxPanel
    for name in fluxpanel FLUXPANEL; do
      if [[ "$bin_dir/$name" -ef "$command_path" ]]; then commands+=" 或 $name"; fi
    done
    echo "输入 $commands 打开管理菜单。"
    ;;
  *) echo "可执行 $command_path，或将 $bin_dir 加入 PATH。" ;;
esac
