# YouTubeLauncher — Android app

Gradle project with two product flavors:

- `admin` → `com.mit.ytlauncher`, launches `MainActivity` (command center)
- `fleet` → `com.mit.ytlauncher.fleet`, launches `FleetActivity` (minimal setup)

Shared code lives in `app/src/main`: `ControlService`, `PlaybackBridgeActivity`,
`TelegramClient`, `TelegramConfig`, `Telemetry`, `PeerTelemetryStore`,
`EventStore`, `FleetState`, `UpdateChecker`, `UpdateInstaller`,
`PlayCommandReceiver`, `BootCompletedReceiver`.

Playback happens only on an explicit button press or Telegram command — there
is **no idle trigger**, no accessibility service and no WebView player. Exact
links/video ids launch `ACTION_VIEW vnd.youtube:<id>` pinned to the YouTube app;
search queries resolve the top result id from YouTube's results page and launch
it the same way, falling back to YouTube's real in-app `ACTION_SEARCH` screen.

## Admin command center

Four tabs — **Overview**, **Devices**, **Activity**, **Settings** — show only
real, locally observable state:

- **Overview:** local node status, real local + peer counts, distribution bar
  and Telegram group topology colored by fresh signed peer heartbeats.
- **Devices:** the directly observable local node (model, Android version,
  battery, network, last poll, last launched video) plus peer cards built from
  Telegram heartbeats. Register each peer's device ID and numeric Bot ID here.
- **Activity:** chronological feed of real local events and peer state changes
  (commands, connection state, heartbeats, config changes, update results).
- **Settings:** Telegram config, token verification (shows this bot's numeric
  ID), the learned/optional telemetry group ID, manual playback, permissions,
  one-tap updates and command reference.

Fleet phones do not include any of these screens. Their single `FleetActivity`
shows node status, copyable device/bot/group IDs, the background-launch
permission, Telegram config, manual play and the one-tap update button.

Updates need no configuration: tap **Update**. It reads
`UpdateChecker.DEFAULT_MANIFEST_URL`, picks `apkUrl` (admin) or `fleetApkUrl`
(fleet), downloads the APK, verifies the signing certificate and starts a
`PackageInstaller` session (you confirm the system dialog).

## Telegram fleet control

```text
You post commands in one private Telegram group
        │
        ├─ device bot 1 ──getUpdates──▶ phone 1 app
        ├─ device bot 2 ──getUpdates──▶ phone 2 app
        └─ device bot N ──getUpdates──▶ phone N app

Each phone ──sendMessage──▶ group (status / help replies / silent heartbeats)
```

Every bot token has its own `getUpdates` offset, so phones cannot consume each
other's commands. Phones make only **outbound HTTPS** requests to
`api.telegram.org`: no ports opened, no VPN, no reachable host.

### 1. Telegram setup (once per phone)

1. [@BotFather](https://t.me/BotFather) → `/newbot`, choose a name and
   username, and copy the token. Repeat for every phone.
2. Create a private group and add all device bots.
3. **Make every bot a group admin** (required by Telegram for bots to receive
   ordinary messages from other bots).
4. Get your numeric user id from [@userinfobot](https://t.me/userinfobot).

Bot-to-Bot Communication Mode and disabled group privacy mode are switched on
automatically by the app via `setMySettings` (`can_communicate_with_bots=true`,
`can_read_all_group_messages=true`) on Verify Token and poller startup.

### 2. Configure each phone

Open the app, grant **Display over other apps**, then fill in:

- **Telegram bot token** — this phone's bot.
- **Device id** — blank uses an auto-generated unique id.
- **Allowed Telegram user ids** — comma-separated numeric ids. Empty allows nobody.
- **Poll interval** — default 15 s, minimum 5 s.

Tap **Save**, then **Verify Token** (calls Telegram `getMe`, enables the
telemetry settings, and shows this bot's numeric Bot ID). Send `/status` in
Telegram to get a status reply in that chat. Saving a different token resets
that bot's update offset to the beginning.

On the admin phone, open **Devices → + Register Device & Bot ID** and bind
each peer's device ID to the numeric Bot ID shown by that peer's Verify Token.

`PlayCommandReceiver` is non-exported (only this app can call it). For adb/MDM
provisioning without UI interaction:

```bash
adb -s <SERIAL> broadcast -a com.mit.ytlauncher.CONFIGURE \
  --es token '<TOKEN>' --es device 'pixel6a-1' \
  --es allowed_users '<YOUR_ID>' --es interval 15 \
  com.mit.ytlauncher
```

### 3. Commands

```text
/play https://youtu.be/RHEzdwlD-Ns              every phone plays that video
/play dQw4w9WgXcQ                               bare video id also works
/play factorio livestream mitanjan              every phone searches and plays
/play -d pixel6a-1 some query                   only that phone
/status                                        every phone posts its status
/status -d pixel6a-1                           only that phone posts
/help
```

A plain message that is a YouTube link or a bare 11-character video id is
treated as a broadcast `/play`. All other plain text is ignored.

Status replies look like:

```text
STATUS pixel6a-1 | last cmd: RHEzdwlD-Ns (14s ago) | last poll: 3s ago | ok | background launch: granted
```

Messages from bots are never treated as commands; only allowlisted user ids
can command the fleet. A target that does not match the phone's device id is
ignored (except `all`).

### Peer telemetry over Telegram

Each bot posts a silent `YTLAUNCHER-TELEMETRY v1 {...}` heartbeat into the
private group about every minute (plus after a playback, poll error or network
change) and deletes its previous heartbeat message. The admin bot reads these
in its existing `getUpdates` poll and caches them locally on the admin phone.

A heartbeat is accepted only when it is a group message, starts with the exact
prefix, has valid JSON, `botId` equals Telegram's `from.id`, the sender equals
the numeric Bot ID registered for that `deviceId`, it is not a duplicate
Telegram update and it is not faster than once per 10 seconds per device.

Derived states use real freshness only: `UNOBSERVED` (never heard), `OFFLINE`
(no heartbeat for 3 minutes), `ERROR` (reported poll error), `STANDBY`
(missing service/config/BAL grant), `ONLINE` (fresh healthy heartbeat).
Heartbeat age is always displayed.

## Build & install

```bash
./build.sh                    # builds both signed release APKs
./install.sh admin            # build + adb install command center
ADB_SERIAL=<SERIAL> ./install.sh fleet   # build + adb install fleet node
```

Outputs:

```text
app/build/outputs/apk/admin/release/app-admin-release.apk
app/build/outputs/apk/fleet/release/app-fleet-release.apk
```

`install.sh` also uses `appops` to grant `SYSTEM_ALERT_WINDOW` and
`REQUEST_INSTALL_PACKAGES` over adb when supported; on a normal phone the user
grants these in Settings.

## Permissions

- `INTERNET` — Telegram Bot API plus YouTube's search results page for query
  resolution.
- `ACCESS_NETWORK_STATE` — active transport (Wi-Fi / mobile / offline) in the UI.
- `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_DATA_SYNC` — persistent
  `ControlService` for Telegram polling.
- `SYSTEM_ALERT_WINDOW` — documented Android background-activity-launch
  exemption so commands can open YouTube while the app is backgrounded. **No
  overlay window is ever drawn.**
- `REQUEST_INSTALL_PACKAGES` — in-app `PackageInstaller` updates (same signing
  certificate verified first).
- `WAKE_LOCK` — keep the CPU awake during Telegram long-polls and the screen on
  during playback.
- `RECEIVE_BOOT_COMPLETED` — restart the control poller after reboot.
