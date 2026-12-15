# 端到端安装与故障排查

[English](SETUP.md)

<a id="source"></a>

## 1. 确认手机里已有数据

1. 在官方运动健康 App 里确认手环刚同步过。保留原来的配对和历史记录，无需解绑、恢复出厂或提取账号 Cookie。
2. 找到 Health Connect。Android 14 及以上可以在系统设置里搜索「Health Connect」或「健康数据共享」。Android 9 至 13 通常需要[从 Google Play 安装](https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata)。先确认手机能打开它。[Android 官方说明](https://developer.android.com/health-and-fitness/health-connect/get-started)
3. 如果官方 App 能直接写入 Health Connect，授权后检查记录即可。需要中转时，在 [Health Sync](https://healthsync.app/) 选择来源和目标，授权要同步的类别，执行一次同步。以华为手环 10 为例，路径是 `华为手环 → 华为运动健康 → Health Sync → Health Connect`。

**通过标志**　在 Health Connect 的数据列表中选一条近期记录，记下类型、日期、时间和来源。只看到 Health Sync 显示成功时，仍要核对记录本身。[不同手环的接入方式](ARCHITECTURE.zh-CN.md)

已经在跑纯后端？跳到[命令行教程](../server/examples/backend-only/README.md)。能登录看板就从[连接手机](#pair)开始。

<a id="deploy"></a>

## 2. 部署带看板的 HealthQuery

准备一台能持续在线的电脑或云服务器。云服务器可以用自己的域名和 Caddy。本地电脑也能运行 Docker，可用稳定的 HTTPS 穿透地址，电脑休眠时服务会离线。**有没有看板取决于安装方式，和机器放在哪里无关。**

以下是首次安装步骤。使用 Linux 或 Windows 的 WSL 终端，准备 Git、Bash、Python 3（含 venv）和 [Docker Compose v2](https://docs.docker.com/compose/install/)。在 WSL 中把仓库克隆到 Linux 用户目录。已有仓库就进入它的 `server/` 目录，跳过克隆。已有部署请保留原来的 `.env`、`secrets/` 和数据库。

```bash
git clone https://github.com/camellia041002/readme-health-mcp.git
cd readme-health-mcp/server
docker compose version
cp -n .env.example .env
```

### 填写域名

用文本编辑器打开刚生成的 `.env`，把所有 `health.example.com` 换成自己的主机名。保留每行原有的协议和路径。以下六行以标准 HTTPS 端口为例，文件中的其他行也要保留。

```dotenv
HEALTHQUERY_PUBLIC_URL=https://health.example.com
HEALTHQUERY_ALLOWED_HOSTS=health.example.com
HEALTHQUERY_CORS_ORIGINS=https://health.example.com
HEALTHQUERY_MCP_ALLOWED_ORIGINS=https://health.example.com
HEALTHQUERY_MCP_ISSUER_URL=https://health.example.com/mcp
HEALTHQUERY_MCP_RESOURCE_URL=https://health.example.com/mcp
```

- `PUBLIC_URL` 是手机访问的地址。`ALLOWED_HOSTS` 只填主机名，省略协议、端口和路径，不要用 `*`。
- 两个 `ORIGINS` 先保留自己的 HTTPS 地址。最后两行是 MCP 授权地址，都以 `/mcp` 结尾。

### 设置密码并启动

在 `server/` 里继续操作。密钥脚本会调用 Python 3，已有 `uv` 时可直接跳到第二段。没有 `uv` 时，先在独立环境中安装密码处理依赖。

```bash
python3 -m venv .venv
source .venv/bin/activate
python3 -m pip install 'pwdlib[argon2]'
```

在交互式终端运行下面的命令。输入两次相同的管理员密码（至少 16 个字符，输入时不显示）。记好这个密码，稍后用它登录网页。密钥只生成一次。

```bash
bash scripts/generate-secrets.sh
cp -n docker-compose.example.yml docker-compose.yml
docker compose up -d --build
docker compose ps
```

**通过标志**　等待 `healthquery` 显示 `healthy`。默认只监听本机 `127.0.0.1:3135`。纯后端示例的 `8000` 是另一种启动方式使用的端口。

### 让手机通过 HTTPS 访问

**自有域名。** 把域名解析到服务器，确认 Caddy 可以使用 80、443 端口。在同一台主机上运行 Caddy 时，把下面这一段加入 Caddyfile，将示例域名换成自己的，验证配置后重新加载。已有反向代理时沿用原来的服务。[Caddy 官方教程](https://caddyserver.com/docs/quick-starts/reverse-proxy)

```caddyfile
health.example.com {
    reverse_proxy 127.0.0.1:3135
}
```

**本地电脑加穿透。** 在同机的穿透工具里将 HTTPS 域名转到 `http://127.0.0.1:3135`，保留原始 Host。网页、`/api/` 和 `/mcp` 都要到同一个服务。只对外提供 HTTPS，保持数据库和后端端口私有。

**通过标志**　用手机浏览器访问 `https://health.example.com/api/health`，确认有 `"status":"ok"`，再打开同一域名的首页并登录。若手机打不开或提示证书不受信任，先解决网络或证书问题。

<a id="pair"></a>

## 3. 连接 ReadMe

1. 从 [Releases](https://github.com/camellia041002/readme-health-mcp/releases/latest) 下载并安装 `ReadMe-v*.apk`。用手机浏览器打开自己的 HTTPS 域名，用设置的管理员密码登录。点 **Devices → Generate enrollment → Copy link**。同一台手机就能完成，无需相机。
2. 在 ReadMe 进入「设置 → 外部集成 → 自托管健康同步 → 连接 HealthQuery」，粘贴完整链接，保留结尾的 `#token=…`。链接只能用一次，5 分钟后过期。看到「HealthQuery 配对成功」再继续。
3. 在系统 Health Connect 中，只给 ReadMe 授权想分享的类别，至少选择有记录的一类。已授权的类别即使没有首页卡片，也能上传和查询。
4. 回到「自托管健康同步」，**打开「启用上传」，再点「立即上传」**。首次安装默认关闭上传。需要定时上传时，检查「ReadMe 上传间隔」。

打开看板的 **Devices**，确认该手机的 **Last successful sync** 有新时间。只需要设置闹钟的读者，完成第 2 小步后直接看[手机闹钟](PHONE-ALARMS.zh-CN.md)，无需授权健康数据。

<a id="clients"></a>

## 4. 连接小机（MCP 客户端）

把下面的示例域名换成自己的。健康查询地址是 `https://health.example.com/mcp`，传输方式选 **Streamable HTTP**。支持 OAuth 的客户端可以在浏览器登录自己的 HealthQuery 并授权。只需选择与你的客户端匹配的一种方式。

### 使用令牌的客户端

1. 登录看板的 **MCP Access**，为每个小机填一个能辨认的名称，保留 `health:read`，点 **Create credential → Copy secret**。只读令牌（PAT）只显示一次，可以单独撤销。
2. 在客户端的 Bearer Token 输入框里只填令牌。如果客户端要求自定义请求头，名称填 `Authorization`，值填 `Bearer <PAT>`，把 `<PAT>` 换成令牌。
3. 配对链接只给手机，管理员密码只用于登录。不要把链接、密码、Cookie 或令牌贴到聊天、截图或公开配置里。

### Codex CLI

```bash
codex mcp add readme_health --url https://health.example.com/mcp
codex mcp login readme_health
```

按浏览器提示授权，用 `codex mcp list` 检查是否已添加。[Codex 文档](https://developers.openai.com/codex/mcp/)

### Claude Code

```bash
claude mcp add --transport http readme_health https://health.example.com/mcp
```

在 Claude Code 里输入 `/mcp`，选择 `readme_health` 并完成授权。[Claude Code 文档](https://code.claude.com/docs/en/mcp)

### Hermes Agent

[当前版 Hermes Agent](https://github.com/NousResearch/hermes-agent/blob/main/website/docs/user-guide/features/mcp.md) 原生支持远程 HTTP MCP，不需要安装本仓库为 Codex 和 Claude 提供的连接器，也不需要修改 ReadMe 服务端。在 `~/.hermes/config.yaml` 中添加同一个 `/mcp` 地址：

```yaml
mcp_servers:
  readme_health:
    url: "https://health.example.com/mcp"
    auth: oauth
```

随后运行 `hermes mcp login readme_health` 完成授权，再重启 Hermes 或使用 `/reload-mcp` 重新加载。若选择 PAT，不使用上面的 `auth: oauth`，改为按 [`server/README.md`](../server/README.md#remote-mcp) 中的通用 `Authorization` 请求头方式配置。OAuth 和 PAT 只是两种授权方式，不影响 MCP 工具兼容性。

## 验证第一次查询

请小机「用 ReadMe 查询我刚才选的那天的步数，告诉我数据时间」。如果你授权的是其他类别，就换成对应的日期和类别。核对 Health Connect 中的记录，再打开 ReadMe 的「谁看过」确认查询。成功后可以按需配置屏幕使用时间和定时上传。

<a id="errors"></a>

## 按现象排查

| 看到的提示或现象 | 先检查这里 |
| --- | --- |
| Health Sync 显示成功，手机仍没数据 | 在 Health Connect 里查具体日期和来源。若没有这条记录，先查官方 App 的同步、导出授权和所选类别。 |
| `Permission denied` 或提示缺少 `pwdlib` | 在 `server/` 用 `bash scripts/generate-secrets.sh`。缺少依赖时先完成上面的 Python 环境步骤。 |
| 已有密钥，脚本拒绝覆盖 | 保留原有 `secrets/`。回到原部署目录核对文件，更新时跳过生成密钥这一步。 |
| HTTPS 页面打不开或 502 | 检查 `docker compose ps`。同机代理默认转到 `127.0.0.1:3135`，手机应访问 HTTPS 域名。 |
| 找不到扫码入口，或提示配对失败 | 网页点 **Copy link**，在「连接 HealthQuery」粘贴包含 `#token=…` 的新链接。检查手机能否打开 `/api/health`。 |
| 提示域名找不到、等待超时或 HTTPS 失败 | 在同一台手机上访问自己的 https://health.example.com/api/health（换成自己的域名）。依次确认域名、网络和证书，不要关闭证书校验。 |
| 提示链接无效、过期或已使用 | 重新生成配对链接，只提交一次。网络中断后旧链接可能已被服务器使用。 |
| 提示服务器拒绝了域名 | 检查下方 Host 一行。仅凭状态码无法确认原因。 |
| 提示配对接口返回 HTTP 状态码，或响应缺少凭据 | 检查代理是否把 POST 到 `/api/device-enrollment/exchange` 送到后端，排除跳转和额外登录页。 |
| 提示手机未能保存凭据 | 服务器可能已有这台设备。先检查手机空间和系统密钥服务，恢复后再生成链接，不要清除应用数据。 |
| 已配对，Devices 仍是 `Never synced` | 给 ReadMe 授权一类有数据的记录，打开「启用上传」，点「立即上传」。 |
| `401 Unauthorized` | 登录看板时用管理员密码。连接 MCP 时检查 OAuth 授权或只读 PAT，避免重复填 `Bearer`。 |
| `403 Invalid Origin` | 核对请求携带的 Origin 和服务器的允许来源。只添加你信任的具体来源。 |
| `421 Invalid Host header` 或 `400 Invalid host header` | 检查代理是否保留了原始 Host，以及 `HEALTHQUERY_ALLOWED_HOSTS` 是否包含该主机名。参见[主机列表说明](../server/examples/backend-only/README.md#核对-host)。 |
| 上传时间刚刚更新，数据还是旧的 | 云端时间表示上传。v1.0.9 的「最近心率」和旧版的「最近读取至」都只显示心率时间。请核对目标指标自己的卡片，再按下方的两段顺序核对。 |

Docker 用户改完 `.env` 后，在原 `server/` 目录运行 `docker compose up -d` 加载新配置。保留原数据库、密钥和手机配对。

## 可选的屏幕使用时间

“应用使用情况访问权限”只提供各 App 在前台使用了多久，不包含截图、输入文字、通知或屏幕内容。不需要这个功能时不要授权即可。

## 自动同步与故障排查

健康数据实际经过两段独立的定时同步：

1. 官方健康 App 先同步手环，Health Sync 再把支持的记录写入 Health Connect。
2. ReadMe 读取 Health Connect 中已经存在的记录，再上传到自己的服务器。

Health Sync 显示成功，只能证明第一段完成，不代表 ReadMe 已经执行了第二段。反过来，ReadMe 刚刚上传成功，也可能只上传了 Health Connect 中较早的测量记录。

[Health Sync 官方说明](https://healthsync.app/about/)其常规同步最频繁为每 15 分钟一次。这个节奏由 Health Sync 和 Android 控制，ReadMe 不能替 Health Sync 设置间隔，也不能从自身的后台任务触发 Health Sync。

ReadMe 只控制第二段，提供关闭、15 分钟、30 分钟、1 小时、3 小时和 6 小时六档，默认 15 分钟。这是 Android 周期任务允许的最短间隔，但系统可能推迟执行，所以它是定时兜底，不是精确的 15 分钟实时计时器。

如果希望数据尽快到达服务器，请在 Health Sync 中开启自动同步，并把 ReadMe 设为每 15 分钟。不要求两边显示相同的设置值，而且 Health Sync 未必向用户开放自定义间隔；关键是两段都在自动运行。即使两边都按 15 分钟运行，它们也是彼此独立、没有对齐起点的任务，等待时间可能叠加。例如 Health Sync 刚错过一次运行，ReadMe 随后又先于它运行，就要继续等下一轮 ReadMe。把 ReadMe 设为 30 分钟、1 小时或更久不会造成错误，但会相应增加第二段的最长计划等待时间。

请在手机上逐项检查：

- 为官方健康 App、Health Sync 和 ReadMe 同时开启自启动和后台运行。部分手机把“自启动”和“电池不限制”做成了两个独立开关。
- 如果希望数据及时更新，为这三个 App 取消严格的电池优化。
- 如果希望尽量减少延迟，确认 Health Sync 自动同步已开启，并把 ReadMe 的“ReadMe 上传间隔”设为“每 15 分钟”。
- 如果 Health Sync 报告计划同步或前台服务失败，检查它的通知权限是否开启。
- 不要“强行停止”链路中的任何 App。App 被强行停止后，Android 会禁止它的后台计划任务，直到用户再次手动打开该 App。
- 确认 Health Sync 中需要的数据类型仍然开启。没有写入 Health Connect 的类别，ReadMe 无法补出来。
- 第一次安装或修复后，分别打开一次 Health Sync 和 ReadMe。先手动执行一次 Health Sync，在 Health Connect 中确认记录，再在 ReadMe 中执行「立即上传」。

不同时间的含义也不同：

- 健康卡片显示的是测量或睡眠实际发生的时间。
- ReadMe 的设备状态显示的是数据到达服务器的时间。
- MCP 只能返回已经走完两段同步的最新测量，所以服务器刚收到上传，也可能仍返回昨天的健康记录。

数据缺失时，按下面的顺序检查：

1. 官方健康 App 中是否已经出现最新值。
2. Health Sync 是否执行成功，并且包含缺失的数据类别。
3. Health Connect 中是否存在该记录，数据来源是谁。
4. 打开 ReadMe 执行「立即上传」，设备上传时间是否前进。
5. 服务端是否收到新的设备批次。
6. 再通过 MCP 查询，并检查“谁看过”记录。
