# flux-panel转发面板 哆啦A梦转发面板

## 特性

- 支持通过 **账号套餐** 管理流量和转发规则数量，并按用户授予隧道使用权限
- 支持 **TCP** 和 **UDP** 协议的转发
- 支持两种转发模式：**端口转发** 与 **隧道转发**
- 支持 **套餐限速** 和 **单条转发规则限速**，两者同时设置时取较低值
- 支持配置 **单向或双向流量计费方式**，灵活适配不同计费模型
- 提供灵活的转发策略配置，适用于多种网络场景


## 部署流程
---
### Docker Compose部署
安装与管理脚本从仓库的 `scripts/` 下载。Release 提供程序、离线压缩包和部署配置。离线部署请将对应架构的压缩包命名为 `offline.zip`，与单独下载的 `offline.sh` 一起传到目标主机，再运行面板提供的离线对接命令。

节点配置 `/etc/gost/config.json` 中的 `addr` 指向面板 API，例如 `https://panel.example.com`。节点启动和每次重连前，通过 `GET /flow/config`（请求头 `X-Node-Secret`）获取 WebSocket 地址。默认响应为 `{"websocketUrl":"/system-info"}`，节点通过 HTTPS 访问 API 时使用同域名的 WSS，流量与设置继续通过原 API 上报。旧面板未提供此接口时，节点沿用原来的 `/system-info` 路径。

如 WebSocket 使用独立域名，在面板部署目录的 `.env` 中设置 `NODE_WEBSOCKET_URL=wss://ws.example.com/system-info`，再执行 `docker compose up -d backend`。节点通过 HTTPS 获取跨域配置，反向代理需支持 WebSocket Upgrade，且证书须受节点信任。

#### 快速部署
面板端(稳定版)：
```bash
curl -L https://raw.githubusercontent.com/wyusgw/flux-panel/refs/heads/main/scripts/panel_install.sh -o panel_install.sh && chmod +x panel_install.sh && ./panel_install.sh
```
节点端(稳定版)：
```bash
curl -L https://raw.githubusercontent.com/wyusgw/flux-panel/refs/heads/main/scripts/install.sh -o install.sh && chmod +x install.sh && ./install.sh

```

面板端(开发版)：
```bash
curl -L https://raw.githubusercontent.com/wyusgw/flux-panel/refs/heads/beta/scripts/panel_install.sh -o panel_install.sh && chmod +x panel_install.sh && FLUX_PANEL_BRANCH=beta ./panel_install.sh
```
节点端(开发版)：
```bash
curl -L https://raw.githubusercontent.com/wyusgw/flux-panel/refs/heads/beta/scripts/install.sh -o install.sh && chmod +x install.sh && FLUX_NODE_BRANCH=beta ./install.sh

```

在目标部署目录运行 `panel_install.sh` 安装主控面板；已有面板请在原 `docker-compose.yml` 和 `.env` 所在目录运行，脚本会注册管理命令并保留现有配置。之后在任意目录输入 `flux-panel` 可更新面板、修改前后端端口、导出数据库备份或卸载。选项 5 显示当前 Compose 项目的容器状态（含已停止的容器），选项 6 可进入运行中的前端、后端或数据库容器，输入 `exit` 返回主菜单。选项 7 可查看全部服务或单一服务的容器日志，支持最近 24 小时、完整日志和每个容器最后 N 行。选项 8、9、10 分别启动、停止、重启容器，选择操作后可指定全部服务、前端、后端或数据库，直接按回车则返回主菜单。启动时可创建缺少的容器，停止时保留容器和数据卷。直接按回车退出。管理命令默认安装在 `/usr/local/bin`，非 root 用户安装在 `~/.local/bin`。

以 root 权限运行在线节点脚本 `install.sh` 后，可在节点服务器的任意目录执行 `flux-node`，打开安装、更新、卸载菜单。菜单顶部显示 GOST 当前运行状态及开机自启设置。选项 2 更新 GOST 节点程序；选项 4 从 GitHub 最新正式发布版更新管理脚本，更新后重新执行 `flux-node` 即可打开新版菜单。选项 5 使用 `VISUAL` 或 `EDITOR` 指定的编辑器（默认 `vi`）编辑 `/etc/gost/config.json`，保存时通过 Python 3 校验配置，并重启原本正在运行的节点。选项 6 通过 `journalctl` 查看 GOST 服务最近 24 小时、全部保留记录或最后 N 行日志。选项 7、8、9 分别启动、停止、重启 GOST 服务。安装入口为 `install.sh`，独立菜单脚本为 `flux-node.sh`，安装位置为 `/usr/local/bin/flux-node`。

确认卸载节点会删除本机 GOST 服务、`/etc/gost`（包括待补送流量）及 `flux-node` 命令，面板上的节点记录和系统日志会保留。确认卸载面板会删除面板容器、网络、数据库及日志卷、部署配置和 `flux-panel` 命令；部署目录内已导出的 SQL 备份会保留。卸载不会自动导出数据库。

#### 管理员账号

- **账号**: admin
- **密码**: 使用面板安装脚本时随机生成安装完成后显示在终端里

> 不通过安装脚本、直接导入 `database/install.sql` 部署时，默认密码仍为 admin，首次登录后请立即修改！


## 免责声明

本项目仅供个人学习与研究使用，基于开源项目进行二次开发。  

使用本项目所带来的任何风险均由使用者自行承担，包括但不限于：  

- 配置不当或使用错误导致的服务异常或不可用；  
- 使用本项目引发的网络攻击、封禁、滥用等行为；  
- 服务器因使用本项目被入侵、渗透、滥用导致的数据泄露、资源消耗或损失；  
- 因违反当地法律法规所产生的任何法律责任。  

本项目为开源的流量转发工具，仅限合法、合规用途。  
使用者必须确保其使用行为符合所在国家或地区的法律法规。  

**作者不对因使用本项目导致的任何法律责任、经济损失或其他后果承担责任。**  
**禁止将本项目用于任何违法或未经授权的行为，包括但不限于网络攻击、数据窃取、非法访问等。**  

如不同意上述条款，请立即停止使用本项目。  

作者对因使用本项目所造成的任何直接或间接损失概不负责，亦不提供任何形式的担保、承诺或技术支持。  


请务必在合法、合规、安全的前提下使用本项目。  

---
## 喝杯咖啡！（USDT）

| 网络       | 地址                                                                 |
|------------|----------------------------------------------------------------------|
| BNB(BEP20) | `******************************************`                          |
| TRC20      | `**********************************`                                  |
| Aptos      | `******************************************************************`  |

[![Star History Chart](https://api.star-history.com/svg?repos=wyusgw/flux-panel&type=Date)](https://www.star-history.com/#wyusgw/flux-panel&Date)

