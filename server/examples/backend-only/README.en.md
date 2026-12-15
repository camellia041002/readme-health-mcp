# Pair ReadMe with a running HealthQuery backend

[简体中文](README.md)

Use this example if your backend is reachable over HTTPS and you have no web dashboard. With the full Docker deployment, follow the [dashboard pairing steps](../../../docs/SETUP.md#pair) to copy the link. **If your phone already uploads records, skip to step 2.**

<details>
<summary>Starting from a fresh checkout? Run the backend alone with Bash and Python 3.11</summary>

Skip this section for an existing deployment and keep its database and secrets. For a new setup, open a dedicated Bash terminal at the repository root. Choose an administrator password of at least 16 characters when prompted. Keep the full `server/` directory so the backend can import its sibling `healthquery_client/`.

```bash
cd server
python3 -m venv .venv
source .venv/bin/activate
python -m pip install -r backend/requirements.txt
cp -n .env.example .env
bash scripts/generate-secrets.sh
```

Edit `server/.env`. Replace each `health.example.com` with your hostname, preserving the scheme and path on each line. Run the following from the same `server/` directory. This uses `server/data/healthquery.db` and listens on loopback only.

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

Keep this terminal open. Forward HTTPS to `127.0.0.1:8000` and check that `https://health.example.com/api/health` returns `"status":"ok"`. A 404 at `/` is expected without the dashboard. In a second terminal, enter `server/`, run `source .venv/bin/activate`, then `cd examples/backend-only`. For later restarts, activate the environment and rerun only the launch command.

</details>

## Before you start

Use a trusted computer and a private terminal with recording and logging off. The backend must have an administrator password configured. Open a terminal in `server/examples/backend-only/` with the backend Python environment active. For a standalone copy of [backend_only.py](backend_only.py), run `python -m pip install httpx==0.28.1` in a virtual environment.

Replace `health.example.com` with your HTTPS hostname. Your phone must be able to reach it. Configure your tunnel or reverse proxy to preserve the original Host and forward both `/api/` routes and `/mcp` to the same backend. Expose only HTTPS and keep the backend port private.

## 1. Pair the phone

```sh
python backend_only.py https://health.example.com
```

At the prompt, enter your HealthQuery administrator password. Typing is hidden. Copy the entire link starting with `https://`, including the final `#token=…`, into **Settings → External Integrations → Self-hosted health sync → Pair with HealthQuery** in ReadMe. It is **valid for five minutes and one use**. Run the command again if it expires.

Once pairing succeeds, grant ReadMe access to the categories you want to share in Health Connect. Return to **Self-hosted health sync**, turn on **Enable upload**, then tap **Upload now**. Note the date and type of one authorized record for verification.

## 2. Connect an MCP client

Skip creating a token if you already have a working read-only credential. Otherwise replace `my-reader` with a recognizable name and run this once per client.

```sh
python backend_only.py https://health.example.com --reader my-reader
```

Enter the same administrator password. The script displays the MCP URL, a credential ID and a read-only personal access token (PAT) shown once. Save the PAT in the client's secret settings and keep the ID for revocation.

| Client setting | Value |
| --- | --- |
| Transport | Streamable HTTP |
| URL | `https://health.example.com/mcp` |
| Authentication | Enter just the PAT in a Bearer Token field. For a custom header, use `Authorization: Bearer <PAT>`. |

Ask the client for the same record type and date. Compare the result with the phone and check the reader name in the access history. **Use the link only on the phone and the PAT only in the intended client.** Keep the link, password, cookies and PAT out of chats, comments and screenshots.

## Troubleshooting

| Symptom | First check |
| --- | --- |
| Login returns 401 or 422 | Confirm the backend has an administrator password configured. Enter the original password. |
| Admin request returns 403 | Match the command's HTTPS origin to `HEALTHQUERY_PUBLIC_URL`, including any custom port. The script uses that origin for the Origin header. |
| Pairing fails or the link has expired | Check the full link, the phone's trust in the certificate and proxy forwarding for `POST /api/device-enrollment/exchange`. Then generate a fresh link. |
| Uploads work but MCP returns 421 Invalid Host header or 400 Invalid host header | Compare the Host received by the backend with the list below. Keep your phone paired. |
| MCP returns 401 | Check that the PAT is valid and that the Authorization header contains exactly one `Bearer` prefix. |

### Host settings

These are the domain-related settings for an existing deployment. Use only hostnames in `HEALTHQUERY_ALLOWED_HOSTS`. Omit the scheme, port and path. Avoid `*`. For local testing alongside your public host, use `health.example.com,127.0.0.1,localhost`.

```dotenv
HEALTHQUERY_PUBLIC_URL=https://health.example.com
HEALTHQUERY_ALLOWED_HOSTS=health.example.com
HEALTHQUERY_MCP_ALLOWED_ORIGINS=https://health.example.com
HEALTHQUERY_CORS_ORIGINS=https://health.example.com
HEALTHQUERY_MCP_ISSUER_URL=https://health.example.com/mcp
HEALTHQUERY_MCP_RESOURCE_URL=https://health.example.com/mcp
```

Restart the backend with the updated environment. When running Uvicorn directly, verify that your launcher loads the environment file. Keep your existing secrets and production settings. A Host change requires no database reset.

<details>
<summary>Which endpoints can I call from my own client?</summary>

Use the same HTTPS origin and session for the admin requests. Set the matching `Origin` header and send JSON bodies.

1. `POST /api/auth/login` with `{"password":"<admin password>"}`. Retain the session cookie.
2. For pairing, `POST /api/devices/enrollment-tokens` with `{}` and read `pairing_url`. The phone exchanges it automatically.
3. To create a PAT, `POST /api/mcp/credentials` with `{"name":"my-reader","scopes":["health:read"]}` and read `token`.
4. Finish with `POST /api/auth/logout`. To revoke a PAT later, sign in again, confirm the ID via `GET /api/mcp/credentials`, call `POST /api/mcp/credentials/{id}/revoke` and log out.

</details>
