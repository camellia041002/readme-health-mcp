# End-to-end setup

[简体中文](SETUP.zh-CN.md)

<a id="source"></a>

## 1. Check for a record on the phone

1. Confirm that the vendor app has synced the wearable. Keep your pairing and history. There is no need to reset the wearable or extract account cookies.
2. Find Health Connect. On Android 14 or later, search Settings. On Android 9–13, you may need to [install it from Google Play](https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata). Confirm that you can open it. [Android guidance](https://developer.android.com/health-and-fitness/health-connect/get-started)
3. If the vendor app writes to Health Connect, grant access and check for a record. Otherwise, select a source and destination in [Health Sync](https://healthsync.app/), authorize the categories you want and sync once. The reference path is `Huawei Band 10 → Huawei Health → Health Sync → Health Connect`.

**Check**　Find a recent record inside Health Connect itself. Note its type, date, time and source, even if Health Sync reports success. [Other wearable setups](ARCHITECTURE.md)

Already running a backend without the dashboard? Follow the [terminal guide](../server/examples/backend-only/README.en.md). If the dashboard opens, go to [phone pairing](#pair).

<a id="deploy"></a>

## 2. Deploy HealthQuery with the dashboard

Choose a machine that can stay online. Use a domain with Caddy on a cloud host or a stable HTTPS tunnel on a local computer. Docker includes the dashboard in either case. The service goes offline when the computer sleeps.

For a fresh installation, use Linux or WSL on Windows with Git, Bash, Python 3 including venv, and [Docker Compose v2](https://docs.docker.com/compose/install/). In WSL, clone into your Linux home directory. Already have a checkout? Start in `server/` and skip cloning. Keep the existing `.env`, `secrets/` and database when updating.

```bash
git clone https://github.com/camellia041002/readme-health-mcp.git
cd readme-health-mcp/server
docker compose version
cp -n .env.example .env
```

### Set the hostname

Edit `.env` and replace every `health.example.com` with your hostname. Keep the existing schemes and paths. These six lines assume standard HTTPS. Keep the other settings in the file.

```dotenv
HEALTHQUERY_PUBLIC_URL=https://health.example.com
HEALTHQUERY_ALLOWED_HOSTS=health.example.com
HEALTHQUERY_CORS_ORIGINS=https://health.example.com
HEALTHQUERY_MCP_ALLOWED_ORIGINS=https://health.example.com
HEALTHQUERY_MCP_ISSUER_URL=https://health.example.com/mcp
HEALTHQUERY_MCP_RESOURCE_URL=https://health.example.com/mcp
```

- `PUBLIC_URL` is the address your phone opens. `ALLOWED_HOSTS` takes just the hostname. Omit the scheme, port and path. Avoid `*`.
- Start with your HTTPS origin in both `ORIGINS` entries. Both MCP authorization URLs end in `/mcp`.

### Set the password and start the server

Stay in `server/`. The secrets helper uses Python 3. If you have `uv`, skip the next block. Otherwise install the password dependency in a virtual environment.

```bash
python3 -m venv .venv
source .venv/bin/activate
python3 -m pip install 'pwdlib[argon2]'
```

Use an interactive terminal. Type the same administrator password twice (at least 16 characters, input hidden). Keep it for dashboard sign-in. Generate secrets only once.

```bash
bash scripts/generate-secrets.sh
cp -n docker-compose.example.yml docker-compose.yml
docker compose up -d --build
docker compose ps
```

**Check**　Wait for `healthquery` to show `healthy`. By default Docker listens on `127.0.0.1:3135` on the host. The separate backend-only example uses port `8000`.

### Make HTTPS reachable from the phone

**Your own domain.** Point DNS at the server and make ports 80 and 443 available to Caddy. When Caddy runs on the same host, add the block below to your Caddyfile, substitute your hostname, validate and reload. If a reverse proxy is already in place, use that service. [Caddy quick start](https://caddyserver.com/docs/quick-starts/reverse-proxy)

```caddyfile
health.example.com {
    reverse_proxy 127.0.0.1:3135
}
```

**Local computer with a tunnel.** Forward the HTTPS address to `http://127.0.0.1:3135` on the same machine. Preserve the original Host. Send the dashboard, `/api/` and `/mcp` to the same service. Expose only HTTPS. Keep the database and backend ports private.

**Check**　On your phone, open `https://health.example.com/api/health`. Look for `"status":"ok"`, then open the home page on that domain and sign in. Resolve connectivity or certificate warnings before pairing.

<a id="pair"></a>

## 3. Connect ReadMe

1. Install `ReadMe-v*.apk` from [Releases](https://github.com/camellia041002/readme-health-mcp/releases/latest). In your phone browser, open your HTTPS address, sign in with the administrator password and choose **Devices → Generate enrollment → Copy link**. You can do this on one phone without a camera.
2. In ReadMe, open **Settings → External Integrations → Self-hosted health sync → Pair with HealthQuery**. Paste the entire link including the final `#token=…`. It expires after five minutes and works once. Wait for confirmation.
3. In Health Connect, grant ReadMe access only to the categories you want to share. Choose at least one with a record. Authorized categories upload even without a home screen card.
4. Return to **Self-hosted health sync**. Turn on **Enable upload** (off by default), then tap **Upload now**. Check the upload interval for scheduled uploads.

Under **Devices**, check that **Last successful sync** shows a new time. For alarms alone, stop after the second pairing step and follow the [alarm guide](PHONE-ALARMS.zh-CN.md). No health permissions are needed for alarms.

Android may postpone periodic work when battery saving is aggressive. Allow background activity for ReadMe, Health Sync, and the wearable app if timely updates matter.

<a id="clients"></a>

## 4. Connect your assistant

Replace the sample hostname below. Use **Streamable HTTP** with `https://health.example.com/mcp` for health queries. OAuth clients can open your HealthQuery sign-in page and request consent. Choose just one of these connection methods.

### Clients with a token field

1. In **MCP Access**, give each assistant a distinct name. Keep `health:read` and select **Create credential → Copy secret**. Each read-only personal access token (PAT) appears once and can be revoked individually.
2. In a Bearer Token field, enter just the PAT. For a custom header, use `Authorization` as the name and `Bearer <PAT>` as the value, replacing `<PAT>` with the token.
3. The pairing link belongs on the phone. Use the administrator password only for sign-in. Keep links, passwords, cookies and tokens out of chats, screenshots and public configuration.

### Codex CLI

```bash
codex mcp add readme_health --url https://health.example.com/mcp
codex mcp login readme_health
```

Authorize in the browser, then check the entry with `codex mcp list`. [Codex documentation](https://developers.openai.com/codex/mcp/)

### Claude Code

```bash
claude mcp add --transport http readme_health https://health.example.com/mcp
```

Enter `/mcp` in Claude Code, select `readme_health` and authorize. [Claude Code documentation](https://code.claude.com/docs/en/mcp)

### Hermes Agent

[Current Hermes Agent releases](https://github.com/NousResearch/hermes-agent/blob/main/website/docs/user-guide/features/mcp.md) support remote HTTP MCP natively. They do not need the repo-local Codex or Claude connector bundle, and no ReadMe server changes are required. Add the same `/mcp` endpoint to `~/.hermes/config.yaml`:

```yaml
mcp_servers:
  readme_health:
    url: "https://health.example.com/mcp"
    auth: oauth
```

Run `hermes mcp login readme_health`, then restart Hermes or use `/reload-mcp`. For PAT authentication, omit `auth: oauth` and use the generic `Authorization` header form documented in [`server/README.md`](../server/README.md#remote-mcp). OAuth and PAT are authorization choices; they do not change MCP tool compatibility.

## Verify a first query

Ask your assistant for the steps on the date you picked and the time of the recorded data. Substitute the category you actually granted. Compare the record with Health Connect and check the reader history in ReadMe. Screen time and scheduled uploads are optional.

<a id="errors"></a>

## Troubleshoot by symptom

| Symptom | First check |
| --- | --- |
| Health Sync reports success but the phone has no data | Check the date and source in Health Connect. If the record is missing, check vendor sync, export permissions and categories. |
| `Permission denied` or missing `pwdlib` | From `server/`, use `bash scripts/generate-secrets.sh`. If dependencies are missing, complete the Python setup above first. |
| The helper refuses to overwrite secrets | Keep `secrets/`. Check the existing deployment directory and skip generating secrets when updating. |
| HTTPS unreachable or 502 | Check `docker compose ps`. The default same-host proxy target is `127.0.0.1:3135`. Open the HTTPS hostname on the phone. |
| Pairing stopped (v1.0.9+) | Follow the dialog. Check DNS or TLS on the phone, Host forwarding for a rejected host, or proxy routing to `/api/device-enrollment/exchange` for unexpected responses. Generate a fresh link for an expired or used link. If pairing was accepted but saving failed, check local storage and keystore before generating a new link. |
| Upload looks recent but a record is old | Check the date on the corresponding card. The dashboard source line shows the heart rate timestamp only. Compare the same metric in Health Connect and in the assistant. |
| No scanner or pairing failed | Use **Copy link** and paste a fresh link including `#token=…` into **Pair with HealthQuery**. Verify `/api/health` on the phone. |
| Paired but Devices shows `Never synced` | Grant at least one category with data, turn on **Enable upload** and tap **Upload now**. |
| `401 Unauthorized` | Use the administrator password for the dashboard. For MCP, check OAuth or the read-only PAT. Include `Bearer` only once. |
| `403 Invalid Origin` | Compare the request Origin with the server’s allowed origins. Allow only specific origins you trust. |
| `421 Invalid Host header` or `400 Invalid host header` | Check that the proxy preserves the original Host and that `HEALTHQUERY_ALLOWED_HOSTS` includes that hostname. [Host settings](../server/examples/backend-only/README.en.md#host-settings) |
| Recent upload with old measurements | Upload and measurement times differ. Follow the two stages below. |

After changing `.env` with Docker, run `docker compose up -d` in the same `server/` directory to load the new settings. Keep the database, secrets and pairing.

## Optional screen time

Usage Access reports per-app foreground duration, not screenshots, typed text, notifications, or screen contents. Leave it disabled to omit the feature.

## Automatic sync and troubleshooting

The health path contains two separate scheduled stages:

1. The vendor health app synchronizes the wearable, then Health Sync exports supported records to Health Connect.
2. ReadMe reads records already present in Health Connect and uploads them to the self-hosted server.

A successful Health Sync run proves only that the first stage completed. It does not prove that ReadMe has already uploaded the new records. Likewise, a recent ReadMe upload can contain older measurements when Health Connect has no newer source data.

[Health Sync's documentation](https://healthsync.app/about/) describes regular synchronization as running no more often than once every 15 minutes. Health Sync and Android control that schedule; ReadMe cannot configure or trigger it.

ReadMe controls only the second stage and offers Off, 15 minutes, 30 minutes, 1 hour, 3 hours, and 6 hours. The default is 15 minutes, the shortest interval supported by Android periodic work. Android may run it later, so it is a safety net rather than an exact timer.

For the freshest server data, enable automatic synchronization in Health Sync and select **Every 15 minutes** under **ReadMe upload interval**. The values do not have to match, and Health Sync may not expose a user-selectable interval; what matters is that both stages are enabled. Even when both run every 15 minutes, their schedules are independent and are not phase-aligned, so their waiting time can add up. A 30-minute, 1-hour, or longer ReadMe interval remains correct but increases the second stage's maximum scheduled wait accordingly.

On the phone, check all of the following:

- Enable auto-start and background activity for the vendor health app, Health Sync, and ReadMe. Some Android vendors expose auto-start separately from the battery setting.
- Remove strict battery optimization for all three apps when timely updates matter.
- For the lowest practical delay, confirm that Health Sync automatic synchronization is enabled and set **ReadMe upload interval** to **Every 15 minutes**.
- Keep notification permission enabled for Health Sync if that app reports scheduled-sync or foreground-service failures.
- Do not force-stop any link in the chain. Android blocks an app's scheduled background work after a force-stop until the user opens the app again.
- Keep Health Sync's desired data categories enabled. A category that is absent from Health Connect cannot be recovered by ReadMe.
- After first installation or repair, open Health Sync and ReadMe once. Run one manual Health Sync, verify the record in Health Connect, then use **Upload now** in ReadMe.

Timestamps have different meanings:

- A health card shows when the measurement or sleep session actually happened.
- ReadMe's device status shows when an upload reached the server.
- MCP can only return the newest measurement that has completed both stages, so a recent upload may still return yesterday's health record.

If data is missing, check the chain in this order:

1. Confirm the newest value is visible in the vendor health app.
2. Run or inspect Health Sync and confirm that category was written.
3. Confirm the record and its source inside Health Connect.
4. Open ReadMe and use **Upload now**; check whether the device upload time advances.
5. Confirm the server received the device batch.
6. Query through MCP, then inspect the reader-audit entry.
