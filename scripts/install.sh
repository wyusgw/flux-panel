#!/bin/bash

command_path="/usr/local/bin/fluxnode"

# 在下载和写入系统目录前检查安装参数，原样转交给节点安装流程。
usage() {
  echo "用法：bash install.sh rel_nodeclient '-t 节点密钥 -u 面板地址 [-p 代理] [-r 旧凭证指纹] [-m]'" >&2
  exit 2
}
if [[ ${1:-} == rel_nodeclient ]]; then
  [[ $# == 2 && "$2" != *$'\n'* && "$2" != *$'\r'* ]] || usage
  # 只按空白分隔参数，不执行传入的 shell 表达式。
  read -r -a options <<< "$2" || usage
  [[ ${options[0]:-} == -t && -n ${options[1]:-} && ${options[2]:-} == -u && -n ${options[3]:-} ]] || usage
  set -- "${options[@]}"
fi
args=()
mirror_first=false
while getopts ":ma:s:p:r:t:u:" opt; do
  case "$opt" in
    m) mirror_first=true ;;
    t) args+=(-s "$OPTARG") ;;
    u) args+=(-a "$OPTARG") ;;
    a|s|p|r) args+=("-$opt" "$OPTARG") ;;
    *) usage ;;
  esac
done
(( OPTIND > $# )) || usage

tag=${FLUX_NODE_RELEASE:-}
if [[ -n "$tag" ]]; then
  [[ "$tag" =~ ^[A-Za-z0-9._-]+$ ]] || exit 1
  ref="refs/tags/$tag"
else
  branch=${FLUX_NODE_BRANCH:-main}
  case "$branch" in main|beta) ;; *) echo "不支持的节点脚本分支" >&2; exit 1 ;; esac
  ref="refs/heads/$branch"
fi
url="https://raw.githubusercontent.com/wyusgw/flux-panel/$ref/scripts/fluxnode.sh"

mkdir -p -- "${command_path%/*}" || exit 1
[[ ! -d "$command_path" ]] || { echo "管理命令路径已被目录占用。" >&2; exit 1; }
staged=$(mktemp "${command_path}.XXXXXX") || exit 1
trap 'rm -f -- "$staged"' EXIT
candidates=("$url")
pins=${FLUX_NODE_RELEASE_PINS:-}
if [[ -n "$pins" ]]; then
  [[ -n "$tag" && "$pins" =~ ^[0-9a-f]{64},[0-9a-f]{64},[0-9a-f]{64}$ ]] || exit 1
  IFS=, read -r manager_sha amd64_sha arm64_sha <<< "$pins"
  mirrors=()
  for prefix in https://ghfast.top/ https://gh-proxy.com/ https://ghproxy.net/; do
    mirrors+=("$prefix$url")
  done
  if [[ "$mirror_first" == true ]]; then
    candidates=("${mirrors[@]}" "$url")
  else
    candidates+=("${mirrors[@]}")
  fi
fi
downloaded=false
for candidate in "${candidates[@]}"; do
  curl --proto '=https' --proto-redir '=https' -fsSL --connect-timeout 10 --max-time 120 -o "$staged" "$candidate" || continue
  if [[ -n "$pins" ]]; then
    digest=$(sha256sum "$staged") && [[ "${digest%% *}" == "$manager_sha" ]] || continue
  fi
  downloaded=true
  break
done
[[ "$downloaded" == true ]] || exit 1
bash -n "$staged" && grep -Fqx '# Flux Panel node manager' "$staged" || exit 1
if [[ -n "$tag" ]]; then
  sed -i "s/^RELEASE_TAG=\"\"$/RELEASE_TAG=\"$tag\"/" "$staged" || exit 1
else
  sed -i "s/^SCRIPT_BRANCH=\"\"$/SCRIPT_BRANCH=\"$branch\"/" "$staged" || exit 1
fi
if [[ -n "$pins" ]]; then
  sed -i -e "s/^PINNED_TAG=.*/PINNED_TAG=\"$tag\"/" \
    -e "s/^AMD64_SHA=.*/AMD64_SHA=\"$amd64_sha\"/" \
    -e "s/^ARM64_SHA=.*/ARM64_SHA=\"$arm64_sha\"/" "$staged" || exit 1
fi
chmod 755 "$staged" && mv -f -- "$staged" "$command_path" || exit 1
echo "节点管理命令已安装，以后输入 fluxnode 即可打开菜单。"
exec "$command_path" install "${args[@]}"
