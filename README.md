# ReadMe Health MCP

[简体中文](README.md) | [English](README.en.md)

ReadMe 是一套自托管的 Android 数据桥，让支持 MCP 的助手读取 Health Connect 中已有的健康数据，也可以为手机设置一次性系统闹钟。

## 快速开始

**先在手机里找一条今天的记录。** 打开 Android 的 Health Connect（健康数据共享），查看步数或心率，确认日期和来源。能看到就可以继续。没有记录时先按[手环同步说明](docs/SETUP.zh-CN.md#source)处理，暂时不用搭服务器。

1. **装手机端。** 到 [Releases](https://github.com/camellia041002/readme-health-mcp/releases/latest) 的 Assets 下载 `ReadMe-v*.apk`。`.sha256` 用于校验。更新已有公开版可直接覆盖安装。
2. **选一个入口。** 手机和小机都需要能访问你自己的 HTTPS 地址。小机使用支持远程 MCP（Streamable HTTP）的客户端。

| 你现在的情况 | 从这里开始 |
| --- | --- |
| 第一次搭建，想用网页管理设备 | [Docker 完整部署](docs/SETUP.zh-CN.md#deploy)，可用云服务器，也可用本地电脑加 HTTPS 穿透 |
| 只运行后端，没有网页看板 | [命令行配对和创建只读凭据](server/examples/backend-only/README.md) |
| 已经能打开 HealthQuery 网页 | [连接手机](docs/SETUP.zh-CN.md#pair) |
| 手机已经上传成功 | [接入 Codex、Claude Code、Hermes 或其他 MCP 客户端](docs/SETUP.zh-CN.md#clients) |

有看板时，在手机浏览器点 **Devices → Generate enrollment → Copy link**。把完整链接粘到 ReadMe 的「连接 HealthQuery」，打开「启用上传」并点「立即上传」。

**怎么知道搭好了？** 请小机查询刚才那条记录，核对时间和数值，再看 ReadMe 的「谁看过」。遇到报错可[按提示查原因](docs/SETUP.zh-CN.md#errors)。

**已经装了，卡住了？** [v1.0.9](CHANGELOG.md) 会在配对失败时给出下一步。配对成功后看「启用上传」，上传成功后看对应卡片的测量日期。首页「最近心率」只代表心率。

<details>
<summary>复制给我的 Agent 进行排查</summary>

```text
先读 docs/SETUP.zh-CN.md 的排查表。依次核对目标日期和指标在 Health Connect、ReadMe 卡片、服务器、只读 MCP 的时间是否一致。只确认到第一处不一致就停，给我一个下一步。已有部署不改配置、不重建、不重新配对。不能访问手机时只问我当前需要确认的那一项。不要索取链接、密钥、截图或健康数值。
```

</details>

只想设置手机闹钟？直接看[闹钟接入](docs/PHONE-ALARMS.zh-CN.md)，无需健康数据权限。

## 数据怎么走

```text
手环或手表 → 官方健康 App → Health Sync（按需）→ Health Connect
                                               │
                                               ▼
                                      ReadMe Android App
                                               │
                                             HTTPS
                                               │
                                               ▼
                                    自托管 HealthQuery 服务
                                               │
                                               ▼
                                         只读 MCP 客户端
```

这套方案不会替换设备原有的官方链路。手环仍然由官方健康 App 管理和同步，ReadMe 只是在 Health Connect 旁边增加一条供小机使用的只读数据通道。

Android App 同时提供本地健康看板，也可以选择读取各应用的前台使用时长。屏幕使用时间权限完全独立，不授权就不会读取或上传这部分数据。

## 手机闹钟

助手通过自托管服务器给 Android 系统「时钟」设置一次性闹钟。ReadMe 的「手机闹钟」看板会显示请求来源、响铃时间和手机回执。手机配对后，在接收设置里启用即可单独使用这项功能。 [安装、部署与接入说明](docs/PHONE-ALARMS.zh-CN.md)

完整 APK 已集成接收器。你也可以把 [Android 接收模块](android/alarm-receiver/) 引用到自己能修改和构建的 App 中。

## 可以读取什么

- 睡眠记录与睡眠阶段
- 心率
- 血氧饱和度
- 生理周期记录（前提是上游写入 Health Connect）
- 步数、活动热量和活动汇总
- Health Connect 提供的运动记录
- 体重、体脂、血压、血糖、体温、呼吸率、静息心率、HRV、距离、营养与其他 Health Connect 标准记录
- 可选的 Android 应用前台使用时长

Android 客户端集中支持 Health Connect 1.1.0 中的 41 类标准健康记录。首页仍只展示常用摘要卡片；没有首页卡片的已授权记录也会上传，MCP 可以按 Health Connect 类型发现和查询。医疗档案（FHIR）不在这一版范围内。

实际能读到哪些数据，取决于设备的官方健康 App 或 Health Sync 向 Health Connect 写入了什么。当前完整验证的组合是华为手环 10、华为运动健康和 Health Sync。其他设备只要能写入兼容的 Health Connect 记录，原则上也可以沿用后面的 ReadMe、服务器和 MCP。

日常查询可以通过一个 MCP 工具一次返回完整的规范化汇总，不需要小机自己拼接多个底层接口。汇总会包含已有的睡眠阶段时长和比例、心率与血氧等指标、活动、运动记录、可选的生理周期和屏幕使用时间，并把 Android 的数字睡眠阶段和运动类型转换成人能读懂的名称。

同一天存在主睡眠和小睡等多段记录时，首页会汇总该日全部不重叠的睡眠段，并可打开纯文字详情页查看每一段的起止时间、时长和已有的深睡、浅睡、快速眼动、清醒统计。不会用模拟曲线代替上游没有提供的数据。

## 隐私边界

- 健康数据只读，项目不会修改 Health Connect 中的记录。
- 各类健康权限互相独立。只授权睡眠，就只读取和上传睡眠；拒绝血氧或生理周期，不会阻止步数、心率等已授权类别同步。
- 首页卡片不是上传白名单。已授权且实际存在的标准记录会进入服务器，即使它没有单独的首页卡片。
- 服务端由使用者自行部署，每个 MCP 凭据都可以单独撤销。
- 「谁看过」会记录凭据名称、查询时间、查询类别与时间范围，以及经过限制的返回摘要。
- 读取者名称由服务器所有者自行配置，项目没有内置私人助理名称。
- 「谁看过」按日期、读取者和同一分钟查询分组；读取者圆点根据配置名称稳定分配通用配色，不包含预设人物身份。
- 屏幕使用时间是可选功能，只统计应用在前台使用了多久，不读取屏幕内容。

## 仓库结构

- [`android/`](android/)：ReadMe Android 客户端和本地看板，基于 Gadgetbridge，使用 AGPL-3.0。
- [`server/`](server/)：HealthQuery 服务端、Web 看板、设备接入、审计记录和 MCP 端点，使用 MIT。
- [`docs/SETUP.zh-CN.md`](docs/SETUP.zh-CN.md)：完整安装、自动同步与故障排查说明。
- [`docs/ARCHITECTURE.zh-CN.md`](docs/ARCHITECTURE.zh-CN.md)：正式链路、替代方案与架构取舍。
- [`docs/PRIVACY.md`](docs/PRIVACY.md)：权限和信任边界。
- [`LICENSE.md`](LICENSE.md)：本仓库的混合许可证说明。
- [`THIRD_PARTY.md`](THIRD_PARTY.md)：第三方来源和许可证清单。

## 版本关系

本仓库是由手机端和服务端两个私人开发主线抽取、脱敏并组合而成的公开发布快照。私库始终保存
最新完整源码，公开版可以在两次正式发布之间暂时晚于私库。公开仓库只保留自托管需要的通用
接口和示例，不包含真实生产域名、凭据、私人读取者名称、数据库、私人截图或部署日志。

## 自动同步

自动更新包含两段互相独立的同步：Health Sync 先把官方健康 App 中的数据写入 Health Connect，随后 ReadMe 再把 Health Connect 中已有的数据上传到自己的服务器。前一段完成，不代表后一段已经完成。

[Health Sync 官方说明](https://healthsync.app/about/)将常规同步频率描述为最频繁每 15 分钟一次；具体执行仍由 Health Sync 和 Android 调度。ReadMe 不能设置或触发 Health Sync，只能决定第二段何时读取 Health Connect。ReadMe 提供关闭、15 分钟、30 分钟、1 小时、3 小时和 6 小时六档，默认 15 分钟；15 分钟也是 Android 周期后台任务允许的最短间隔。

如果希望数据尽快到达服务器，请开启 Health Sync 自动同步，并把 ReadMe 设为每 15 分钟。两个 15 分钟任务彼此独立，不会自动同时触发，端到端等待可能叠加；把 ReadMe 设得更慢不会影响数据正确性，但会增加 Health Connect 已有新数据后等待上传的时间。手机的省电、后台限制、网络状态或“强行停止”也可能继续推迟或停止任务。请为官方健康 App、Health Sync 和 ReadMe 开启自启动与后台运行，并取消严格的电池限制；若 Health Sync 报告自动同步失败，也要检查它的通知权限。

卡片中的日期和时间是健康数据的实际测量时间，不是 ReadMe 最近一次上传到服务器的时间。完整检查清单和排查顺序见[安装与故障排查](docs/SETUP.zh-CN.md#自动同步与故障排查)。

## 重要限制

ReadMe 不会通过蓝牙直接连接华为手环。手环连接仍由华为运动健康负责，Health Sync 将支持的数据转入 Health Connect。Android 的后台调度属于尽力执行；手机省电策略过于严格时，同步可能延迟。

## 许可证

`android/` 使用 AGPL-3.0，并保留 Gadgetbridge 的来源和署名；`server/` 使用 MIT。详细边界见仓库根目录的[许可证说明](LICENSE.md)、[第三方清单](THIRD_PARTY.md)以及两个子目录中的完整许可证文件。
