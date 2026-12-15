# ReadMe Health MCP

[简体中文](README.md) | [English](README.en.md)

ReadMe is a self-hosted Android bridge. MCP-compatible assistants can read Health Connect data and optionally set one-time alarms in the phone's system Clock.

Download the Android APK from [GitHub Releases](https://github.com/camellia041002/readme-health-mcp/releases/latest). Existing public installs can upgrade in place.

```text
wearable -> vendor health app -> Health Sync -> Health Connect
                                              |
                                              v
                                      ReadMe Android app
                                              |
                                           HTTPS
                                              |
                                              v
                                  self-hosted HealthQuery server
                                              |
                                              v
                                      read-only MCP clients
```

The Android app also provides a local dashboard and an optional screen-time source. Screen-time access is separate and can be left disabled.

## Phone alarms

Pair your phone with the self-hosted server, enable alarm reception in ReadMe, and connect the assistant to the dedicated HTTPS `/alarm-mcp` endpoint. The public APK includes the same [Android receiver module](android/alarm-receiver/) available for other buildable Android apps. [Setup and protocol guide (Chinese)](docs/PHONE-ALARMS.zh-CN.md)

## What it can read

- sleep sessions and stages
- heart rate
- blood oxygen
- menstrual period records, when the source writes them to Health Connect
- steps, active calories, and activity summaries
- exercise records exposed by Health Connect
- weight, body composition, blood pressure, blood glucose, temperature, respiration, resting heart rate, HRV, distance, nutrition, and other standard Health Connect records
- optional Android app foreground-usage totals

The Android client has a central catalog for all 41 standard record classes in Health Connect 1.1.0. The home screen remains a curated overview; authorized records without a home card are still uploaded and can be discovered and queried through MCP. Personal Health Record/FHIR resources are outside this release.

Data availability depends on what the wearable's companion app or Health Sync writes into Health Connect. The reference setup is Huawei Band 10 with Huawei Health and Health Sync; other devices can work when they populate compatible Health Connect records.

For ordinary daily questions, MCP clients can request one normalized summary instead of joining several low-level records. The summary includes available sleep-stage durations and percentages, vitals, activity, workouts, optional menstrual periods, and optional screen time; Android numeric sleep and exercise codes are translated into stable names.

When one day contains a main sleep and one or more naps, the home card totals all distinct sessions for that day. A text-only detail screen lists every interval, duration, and available deep/light/REM/awake totals without inventing a chart for data the source did not provide.

## Privacy model

- Health data is read only. The project does not edit Health Connect records.
- Health categories are independent. Granting only sleep uploads only sleep; denying oxygen or menstrual access does not block already authorized steps, heart rate, or other categories.
- Dashboard cards are not an upload allowlist. Authorized standard records are bridged even when they have no dedicated home card.
- The server is self-hosted and MCP credentials are independently revocable.
- Reader audit records the named credential, query time, requested categories/range, and a bounded result summary.
- Reader names are configured by the server owner; no private assistant name is built in.
- Reader audit groups events by date, configured reader, and same-minute query. Identity dots use a stable generic color derived from the configured name and do not encode preset people.
- Screen-time access is optional and does not read screen contents.

## Repository layout

- [`android/`](android/) — ReadMe Android client and local dashboard (AGPL-3.0; Gadgetbridge-derived).
- [`server/`](server/) — HealthQuery server, web dashboard, enrollment, audit, and MCP endpoint (MIT).
- [`docs/SETUP.md`](docs/SETUP.md) — end-to-end installation.
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — supported path, alternatives, and architecture trade-offs.
- [`docs/PRIVACY.md`](docs/PRIVACY.md) — permissions and trust boundaries.
- [`THIRD_PARTY.md`](THIRD_PARTY.md) — provenance and license map.

## Release relationship

This public repository is a sanitized release snapshot assembled from separate private Android and server
development sources. Private development remains the source of truth and may move ahead between public releases.
The public tree contains only generic self-hosting interfaces and examples; production domains, credentials,
private reader names, databases, screenshots and deployment logs are not copied here.

## Quick start

Running the backend without a dashboard? Use the [backend-only guide](server/examples/backend-only/README.en.md) to generate a phone pairing link and a read-only MCP credential from the terminal.

1. Deploy the server using `server/docker-compose.example.yml` and an HTTPS domain.
2. Install the APK from this repository's Releases page, or build `android/` yourself.
3. In the server dashboard, generate a device enrollment QR and scan it in ReadMe.
4. Grant only the Health Connect record types you want to share. At least one category is enough; ungranted categories are neither read nor uploaded.
5. Create a named, read-only MCP credential for each assistant.

See [the full setup guide](docs/SETUP.md) before exposing the server to the internet.

## Automatic sync

Automatic updates contain two independent stages: Health Sync first writes records from the vendor health app into Health Connect, and ReadMe then uploads records already present in Health Connect to the self-hosted server. Finishing the first stage does not mean the second stage has already run.

[Health Sync's documentation](https://healthsync.app/about/) describes regular synchronization as running no more often than once every 15 minutes; actual execution is still scheduled by Health Sync and Android. ReadMe cannot configure or trigger Health Sync. It controls only the second stage and offers Off, 15 minutes, 30 minutes, 1 hour, 3 hours, and 6 hours. The default is 15 minutes, which is also Android's minimum interval for periodic background work.

For the freshest server data, enable automatic synchronization in Health Sync and select 15 minutes in ReadMe. The two 15-minute jobs are independent and are not phase-aligned, so their waiting time can add up. A longer ReadMe interval remains correct but adds more time after a new record has reached Health Connect. Battery saving, background restrictions, network conditions, or force-stopping an app can delay or stop the chain further. Allow auto-start and background activity for the vendor health app, Health Sync, and ReadMe, and remove strict battery restrictions. If Health Sync reports an automatic-sync failure, also check its notification permission.

Dates and times on health cards are measurement timestamps, not the time when ReadMe most recently uploaded to the server. See [setup and troubleshooting](docs/SETUP.md#automatic-sync-and-troubleshooting) for the full checklist.

## Important limitation

ReadMe does not talk to a Huawei band over Bluetooth. Huawei Health remains responsible for the band connection; Health Sync moves supported records into Health Connect. Android background scheduling is best-effort, so battery restrictions can delay a sync.

## License

The Android subtree is AGPL-3.0 and retains Gadgetbridge attribution. The server subtree is MIT. See the repository-level [license notice](LICENSE.md), [THIRD_PARTY.md](THIRD_PARTY.md), and the license files inside each subtree.
