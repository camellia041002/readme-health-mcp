# 只运行了 HealthQuery 后端，怎么连接 ReadMe？

[English](README.en.md)

已经能通过自己的 HTTPS 域名访问后端，但没有网页看板？按下面两步连接手机和小机。用 Docker 完整部署且能打开看板的读者，按[看板配对步骤](../../../docs/SETUP.zh-CN.md#pair)复制链接即可。**已经能上传数据的手机可以跳过第一步。**

<details>
<summary>还没启动后端？从全新仓库启动纯后端（Bash，Python 3.11）</summary>

已有服务的读者跳过此节，保留原来的密钥和数据库。新安装时，在仓库根目录打开一个独立的 Bash 终端，按提示设置至少 16 个字符的管理员密码。保留整个 `server/` 目录，后端还会导入同级的 `healthquery_client/`。

```bash
cd server
python3 -m venv .venv
source .venv/bin/activate
python -m pip install -r backend/requirements.txt
cp -n .env.example .env
bash scripts/generate-secrets.sh
```

编辑 `server/.env`，把所有 `health.example.com` 换成自己的域名，保留每行原有的协议和路径。在刚才的 `server/` 目录执行以下命令。它使用本地的 `server/data/healthquery.db`，只监听本机。

```bash
(
  set -eu
  umask 077
  export DB_PATH=data/healthquery.db
  export HEALTHQUERY_ADMIN_PASSWORD_HASH_FILE=secrets/admin-password-hash
  export HEALTHQUERY_SESSION_SECRET_FILE=secrets/session-secret
  HEALTHQUERY_INGEST_TOKEN=$(<secrets/ingest-token)
  HEALTHQUERY_READ_TOKEN=$(<secrets/read-token)
  export HEALTHQUERY_INGEST_TOKEN HEALTHQUERY_READ_TOKEN
  exec python -m uvicorn main:app --app-dir backend --env-file .env --host 127.0.0.1 --port 8000
)
```

保持终端运行。把 HTTPS 入口转发到 `127.0.0.1:8000`，访问 `https://health.example.com/api/health` 确认返回 `"status":"ok"`。没有网页时根路径 `/` 返回 404 是正常的。另开终端，进入 `server/` 并运行 `source .venv/bin/activate`，再执行 `cd examples/backend-only`。以后重启只需激活环境并执行上面的启动命令。

</details>

## 开始前

后端应已配置管理员密码。只在自己信任的电脑上操作，暂停录屏和终端日志。使用安装了后端依赖的 Python 环境，在 `server/examples/backend-only/` 目录打开终端。单独使用 [backend_only.py](backend_only.py) 时，可在虚拟环境中运行 `python -m pip install httpx==0.28.1`。

把下文的 `health.example.com` 换成自己的 HTTPS 域名，手机也要能访问。使用穿透或反向代理时，请保留原始 Host，把 `/api/` 下的请求和 `/mcp` 都转到同一个后端。只开放 HTTPS 入口，后端端口留在本机或内部网络。

## 1. 连接手机

```sh
python backend_only.py https://health.example.com
```

在提示后输入 HealthQuery 管理员密码，输入时不会显示。复制输出中从 `https://` 开始的完整链接，保留末尾的 `#token=…`，粘到 ReadMe 的「设置 → 外部集成 → 自托管健康同步 → 连接 HealthQuery」。链接 **5 分钟内有效，只能使用一次**。过期就重新运行上面的命令。

看到「HealthQuery 配对成功」后，在 Health Connect 给 ReadMe 授权你愿意分享的类别。回到「自托管健康同步」，**打开「启用上传」，再点「立即上传」**。记下一条已授权记录的日期和类型，稍后用于核对。

## 2. 让小机查询

如果已有可用的只读凭据，直接配置客户端即可。需要新凭据时，把 `my-reader` 换成方便辨认的名字，每个客户端运行一次。

```sh
python backend_only.py https://health.example.com --reader my-reader
```

输入同一个管理员密码。脚本会显示 MCP 地址、凭据 ID 和一次性展示的只读令牌（PAT）。把令牌存进客户端的密钥设置，保留凭据 ID 便于以后撤销。

| 客户端配置 | 填写内容 |
| --- | --- |
| 传输方式 | Streamable HTTP |
| 服务地址 | `https://health.example.com/mcp` |
| 认证 | Bearer Token 输入框只填 PAT。手动配置请求头时填 `Authorization: Bearer <PAT>` |

请小机查刚才选定日期和类型的记录，和手机核对，再到「谁看过」确认读取者名称。**配对链接只给手机，PAT 只给对应客户端。** 不要把链接、密码、Cookie 或 PAT 发到聊天、评论或截图中。

## 出错时先查这一项

| 现象 | 第一步 |
| --- | --- |
| 登录返回 401 或 422 | 确认后端已配置管理员密码，输入原密码。 |
| 管理接口返回 403 | 检查命令中的 HTTPS 地址与 `HEALTHQUERY_PUBLIC_URL` 一致，包括非默认端口。脚本用这个地址发送 Origin。 |
| 手机提示配对失败或过期 | 确认复制了完整链接，手机信任该 HTTPS 证书，且代理能转发 `POST /api/device-enrollment/exchange`。再生成一条新链接。 |
| 上传成功，连 MCP 返回 421 Invalid Host header 或 400 Invalid host header | 核对后端实际收到的 Host 和下面的主机列表。无需重新配对。 |
| MCP 返回 401 | 确认客户端使用有效的只读 PAT，且请求头中只有一个 `Bearer` 前缀。 |

### 核对 Host

以下是已有部署中与域名相关的配置节选。只把域名写进 `HEALTHQUERY_ALLOWED_HOSTS`，不要带协议、端口或路径。不要用 `*`。公网域名与本机都要测试时，可用 `health.example.com,127.0.0.1,localhost`。

```dotenv
HEALTHQUERY_PUBLIC_URL=https://health.example.com
HEALTHQUERY_ALLOWED_HOSTS=health.example.com
HEALTHQUERY_MCP_ALLOWED_ORIGINS=https://health.example.com
HEALTHQUERY_CORS_ORIGINS=https://health.example.com
HEALTHQUERY_MCP_ISSUER_URL=https://health.example.com/mcp
HEALTHQUERY_MCP_RESOURCE_URL=https://health.example.com/mcp
```

让启动后端的进程加载新变量，再重启。直接运行 Uvicorn 时，确认启动方式实际加载了该环境文件。保留原有密钥和生产安全配置。只改 Host 无需重建数据库。

<details>
<summary>自己写客户端时调用哪些接口？</summary>

以下请求都用同一 HTTPS 入口和会话。管理请求带上与入口一致的 `Origin`，请求体为 JSON。

1. `POST /api/auth/login`，传 `{"password":"<管理员密码>"}`，保留会话 Cookie。
2. 配对时调用 `POST /api/devices/enrollment-tokens`，传 `{}`，取 `pairing_url`。手机自动兑换链接。
3. 需要新 PAT 时调用 `POST /api/mcp/credentials`，传 `{"name":"my-reader","scopes":["health:read"]}`，取 `token`。
4. 管理操作完成后调用 `POST /api/auth/logout`。之后要撤销某个 PAT 时，重新登录，确认 `GET /api/mcp/credentials` 中的 ID，调用 `POST /api/mcp/credentials/{id}/revoke`，再退出。

</details>
