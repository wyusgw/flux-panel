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
#### 快速部署
面板端(稳定版)：
```bash
curl -L https://raw.githubusercontent.com/wyusgw/flux-panel/refs/heads/main/panel_install.sh -o panel_install.sh && chmod +x panel_install.sh && ./panel_install.sh
```
节点端(稳定版)：
```bash
curl -L https://raw.githubusercontent.com/wyusgw/flux-panel/refs/heads/main/install.sh -o install.sh && chmod +x install.sh && ./install.sh

```

面板端(开发版)：
```bash
curl -L https://raw.githubusercontent.com/wyusgw/flux-panel/refs/heads/beta/panel_install.sh -o panel_install.sh && chmod +x panel_install.sh && ./panel_install.sh
```
节点端(开发版)：
```bash
curl -L https://raw.githubusercontent.com/wyusgw/flux-panel/refs/heads/beta/install.sh -o install.sh && chmod +x install.sh && ./install.sh

```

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

