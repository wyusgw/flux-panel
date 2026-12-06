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
  if [[ -f docker-compose.yml && -f .env ]] && grep -q 'container_name: gost-mysql' docker-compose.yml &&
      grep -q '^FRONTEND_PORT=' .env && grep -q '^BACKEND_PORT=' .env; then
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
command_path="$bin_dir/flux-panel"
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
  printf 'installed_panel_command=%q\n' "$command_path"
  printf 'cd -- %q || exit 1\n' "$deployment"
  tail -n +2 "$stage/manager"
} > "$stage/flux-panel"
chmod 755 "$stage/flux-panel"
if [[ "$existing" == false ]]; then
  "$stage/flux-panel" install
else
  echo "已识别当前目录的面板部署，直接注册管理命令。"
fi
mv -f -- "$stage/flux-panel" "$command_path"
echo "管理命令已安装：$command_path"
case ":$PATH:" in
  *":$bin_dir:"*) echo "输入 flux-panel 打开管理菜单。" ;;
  *) echo "可执行 $command_path，或将 $bin_dir 加入 PATH。" ;;
esac
