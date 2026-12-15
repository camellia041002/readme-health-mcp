# 让助手设置 Android 系统闹钟

在你平常使用的聊天入口里说「明早八点叫我」，助手调用手机闹钟工具，ReadMe 把一次性闹钟交给 Android 系统「时钟」。系统保存闹钟后，响铃由手机负责。

```mermaid
flowchart LR
    Chat["聊天入口"] --> Agent["支持 MCP 的助手"]
    Agent -->|"HTTPS /alarm-mcp<br/>助手的专用凭据"| Server["自托管服务器<br/>接收请求、查重、保存回执"]
    Android["可自行构建的 Android 接收端<br/>ReadMe 集成了参考模块"] -->|"设备凭据<br/>取请求和上传回执"| Server
    Android --> Clock["Android 系统时钟"]
```

ReadMe 的手机闹钟与健康同步共用服务器配对。健康上传由 Android 定期调度，闹钟接收使用独立的后台连接。只使用闹钟时，在手机上配对并启用闹钟接收即可。

## 安装带闹钟的 ReadMe

1. 从 [GitHub Releases](https://github.com/camellia041002/readme-health-mcp/releases/latest) 下载公开版 APK。手机需要 Android 以及能接收标准闹钟指令的系统时钟。
2. 按 [服务器安装说明](SETUP.zh-CN.md) 部署本仓库的 `server/`，配置手机可访问的 HTTPS 地址。按[手机配对说明](SETUP.zh-CN.md#pair)复制并粘贴配对链接。只用闹钟时，配对成功即可，不必启用健康上传。
3. 在登录状态下打开自己服务器的 `/api/devices`，从已配对手机的记录复制 `device_id`。当前部署选择一台接收手机，可给多位助手单独授权。
4. 在服务器上生成助手凭据。把下面的名称改成你自己的助手标识，每个标识使用英文字母、数字、点、横杠或下划线。

```bash
python3 - <<'PY'
import hashlib
import json
import secrets

agents = ["assistant-a", "assistant-b"]
hashes = {}
for name in agents:
    token = secrets.token_urlsafe(32)
    print(f"{name} 的 MCP Bearer 凭据  {token}")
    hashes[name] = hashlib.sha256(token.encode()).hexdigest()
print("README_ALARM_AGENTS='" + json.dumps(hashes, separators=(",", ":")) + "'")
PY
```

5. 在 `server/.env` 加上 `README_ALARM_DEVICE_ID`，填入第 3 步的设备 ID。把第 4 步生成的整行 `README_ALARM_AGENTS` 也放进去。在 `server/` 运行以下命令让配置生效。

```bash
docker compose -f docker-compose.example.yml up -d --build
```

6. 打开 ReadMe 首页菜单的「手机闹钟」→「接收设置」，打开「允许助手设置系统闹钟」。按提示给 ReadMe 允许「在其他应用上层显示」，这是 Android 用于后台交接的权限。部分手机还需要在系统的省电或后台管理设置里允许 ReadMe 后台运行。
7. 在助手客户端添加 Streamable HTTP MCP。地址填 `https://health.example.com/alarm-mcp`，把域名换成自己的。在连接的请求头中添加 `Authorization: Bearer <第 4 步为这位助手生成的完整凭据>`。如果你配置了反向代理路径白名单，要把 `/alarm-mcp` 和 `/api/phone-alarms/v1/` 转发到本服务。

现有的健康数据 MCP 入口是 `/mcp`。手机闹钟的 `/alarm-mcp` 使用专用凭据，手机接收和查看回执使用配对后的设备凭据。更换某位助手的密钥时，更新其哈希并重新创建容器即可。

## 工具与回执

| 工具 | 用途 |
| --- | --- |
| `set_phone_alarm` | 请求一次性闹钟。传入带时区的日期与时间，精确到分钟，选择该时间的下一次出现。可以带名称。 |
| `get_phone_alarm` | 用请求号查询这条闹钟的最新回执。 |
| `list_agent_alarm_requests` | 查看已授权助手的即将响铃请求和接收端状态。 |

同一分钟已有有效请求时，返回 `already_exists`，并带原请求号和原状态。设备看板按凭据标识显示来源。

| 回执 | 含义 |
| --- | --- |
| `pending` | 等手机接收。离线请求最多等 20 分钟，且在目标时间前 5 秒停止投递。 |
| `handed_off` | 手机已交给系统时钟，等待观察到请求的时间。 |
| `scheduled` | Android 报出的下一响与请求时间一致。 |
| `unconfirmed` | 投递窗口已结束，或者手机回传了交接过程中的不确定结果。 |
| `failed` | 手机报告了权限、时钟可用性或投递时间等错误。 |

Android 的公开接口只提供下一响，所以排在其他闹钟后面的请求可能稍后才确认。闹钟的完整列表、修改、关闭和删除都在系统「时钟」。手机离线、后台被停用或系统限制后台时，服务器会等接收端恢复。响铃时间和备注由系统时钟管理。

## 接进自己的 Android App

在你能修改并重新构建的 Android App 中引用 [同一份接收模块](../android/alarm-receiver/README.md)，或者按下面的接口实现自己的接收器。聊天入口可以继续使用你平时的软件。

使用本仓库后端时，宿主 App 可以拿管理员生成的配对链接，向 `POST /api/device-enrollment/exchange` 提交其中的 `token`，以及 `platform: "android"` 和自选的 `device_name`。加密保存响应里的 `device_token` 和服务器地址，由宿主的凭据读取器提供给模块。接收手机的 `device_id` 可以从同一响应取得。

- 手机用已配对的设备凭据调用 `POST /api/phone-alarms/v1/poll`。请求带 `native_clock: true`、`ready`、`wait_seconds`（0–18）、`results` 和可选的 `clock.next_alarm_at`。时间戳单位是 Unix 秒。响应的 `commands` 包含请求号、响铃时间、备注和投递截止时间。
- 接收端处理闹钟后，在下一次请求的 `results` 回传 `command_id`、`state` 与可选的 `detail`。带 `clock_handoff` 的 `scheduled` 回执表示已转交，服务器显示为 `handed_off`。后续时间核验共用同一条请求。
- 接收端用 `GET /api/phone-alarms/v1/history` 读取自己的看板。助手可用专用凭据调用 `GET/POST /api/phone-alarms/v1/commands`，或使用 `/alarm-mcp`。

队列和回执实现位于 [服务端的手机闹钟目录](../server/backend/phone_alarm/)。

Android 接收代码遵循 [AGPL-3.0 许可证](../android/LICENSE)，自托管后端遵循 [MIT 许可证](../server/LICENSE)。上游来源见 [项目来源和许可证清单](../THIRD_PARTY.md)。Android 时钟行为见 [AlarmClock](https://developer.android.com/reference/android/provider/AlarmClock) 和 [AlarmManager](https://developer.android.com/reference/android/app/AlarmManager#getNextAlarmClock())。
