# YouTubeLauncher — Android app

This folder is the Android/Gradle project (app module + bootstrap installer).
There is no backend and no PC client: the app talks directly to the Telegram
Bot API with one bot token per phone.

Playback happens only on an explicit button press or Telegram command — there
is **no idle trigger**.

- **Unlocked:** open the YouTube app → tap Search → type the query → submit →
  tap the first video result.
- **Locked (PIN/pattern keyguard):** resolve the first result over HTTPS and
  play it in the app's own show-when-locked `PlayerActivity` (audio starts
  without unlocking). An exact link plays directly in that player.

The app has one manual **Play now** field: enter a link, video id, or search
query, or just send the same text as a Telegram command.

Updates need no configuration: tap **Update** in the app. It checks the
manifest at `UpdateChecker.DEFAULT_MANIFEST_URL`, downloads the APK, verifies
its signing certificate, and starts a `PackageInstaller` session (you confirm
the system dialog). Use the bootstrap APK only for the first install.

## Telegram fleet control

```text
You post commands in one private Telegram group
        │
        ├─ device bot 1 ──getUpdates──▶ phone 1 app
        ├─ device bot 2 ──getUpdates──▶ phone 2 app
        └─ device bot N ──getUpdates──▶ phone N app

Each phone ──sendMessage──▶ group (status / help replies)
```

Every bot token has its own `getUpdates` offset, so phones cannot consume each
other's commands. Phones make only **outbound HTTPS** requests to
`api.telegram.org`: no ports opened, no VPN, no reachable host, works on any
network including mobile data.

### 1. Telegram setup (once per phone)

1. Message [@BotFather](https://t.me/BotFather) → `/newbot`, choose a name and
   username, and copy the token. Repeat for every phone.
2. Create a private group and add all device bots.
3. For each bot, message @BotFather `/setprivacy` → **Disable**, then remove
   and re-add the bot to the group. Bots with privacy mode enabled do not see
   ordinary group messages.
4. Get your numeric user id from [@userinfobot](https://t.me/userinfobot).

Bot-to-Bot Communication Mode is **not** needed: you are a human posting the
commands, and status replies are only read by you.

### 2. Configure each phone

Open the app and fill in **Telegram fleet control**:

- **Telegram bot token** — the token for *this* phone's bot.
- **Device id** — blank uses an auto-generated unique id; `pixel6a-1` etc.
  is easier to target.
- **Allowed Telegram user ids** — comma-separated numeric ids. Empty means
  nobody is allowed.
- **Poll interval** — default 15 s, minimum 5 s.

Tap **Save settings**, then **Test connection** (calls Telegram `getMe`).
Send `/status` in Telegram to get a status reply in that chat.

The poller lives in the accessibility service, so it must be enabled
(`./unrestrict.sh` handles that over adb). Settings are in
`SharedPreferences` and survive restarts. Saving a new token resets that bot's
update offset to the beginning.

`PlayCommandReceiver` is non-exported (only this app can call it); an MDM with
a device-owner profile can provision the same `SharedPreferences` directly.

### 3. Commands

Post these in the group:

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
STATUS pixel6a-1 | last cmd: RHEzdwlD-Ns (14s ago) | last poll: 3s ago | ok
```

Messages from bots and from user ids outside the allowlist are ignored. A
target that does not match the phone's device id is ignored (except `all`).

## Build & install

```bash
./install.sh                       # build + adb install the app + enable a11y
./build-bootstrap.sh               # installer APK with the app embedded
adb install -r bootstrap/build/outputs/apk/release/bootstrap-release.apk
./unrestrict.sh                    # re-enable the accessibility service after install
```

The bootstrap installer contains the newest app APK as `payload.apk`; verify
the payload checksum against the app APK:

```bash
sha256sum app/build/outputs/apk/release/app-release.apk \
          bootstrap/src/main/assets/payload.apk
```

See `README-BYPASS.md` for the accessibility/restricted-settings background.

## Permissions

- `INTERNET` — Telegram Bot API (`getUpdates` / `sendMessage`) plus YouTube
  result and embed pages when the keyguard blocks UI automation.
- `WAKE_LOCK` — keep the CPU awake during Telegram long-polls and the screen
  on during playback.
- Accessibility — drives the YouTube UI and keeps the service alive for
  polling / background launches. It only reads YouTube's window and extracts
  11-character video ids.
