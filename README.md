# YouTubeLauncher

Remote-controlled YouTube player for a fleet of Android phones. Post a YouTube
link, video id or search text in a private Telegram group; each phone opens the
video in the real YouTube app.

There is **no backend, no cloud account, no VPN and no port forwarding**. Each
phone has its own Telegram bot token and reads its own message queue directly
from `api.telegram.org` over outbound HTTPS.

```
Private Telegram group
   ├── /play https://youtu.be/...        every phone plays
   ├── /play -d pixel6a-1 some query     only that phone plays
   └── /status                           each phone posts its status

phone bot 1 ──getUpdates──▶ Telegram   phone app 1
phone bot 2 ──getUpdates──▶ Telegram   phone app 2
...
```

## Two editions

| Edition | Application ID | What it contains |
| --- | --- | --- |
| **Admin** (`app-admin-release.apk`) | `com.mit.ytlauncher` | Matrix-inspired fleet command center (Overview, Devices, Activity, Settings) + Telegram control service |
| **Fleet** (`app-fleet-release.apk`) | `com.mit.ytlauncher.fleet` | Minimal Telegram provisioning screen + control service; **no command center UI or code** |

Install the admin APK only on the admin phone. Fleet phones get the fleet APK,
which is smaller and has no dashboard, peer registry or command-center resources.

## Real YouTube views, no accessibility

There is **no accessibility service**, no screen reading, no UI automation and
no embedded WebView player:

- An exact YouTube link or bare 11-character video id launches
  `ACTION_VIEW vnd.youtube:<id>` pinned to `com.google.android.youtube`.
- Any other text resolves the first video id from YouTube's own search results
  page and launches that exact video through the same intent. If the lookup
  fails, YouTube's real in-app search (`ACTION_SEARCH`) is opened instead.

Every video is played by the YouTube app itself, so YouTube sees genuine watch
views. A secure keyguard cannot be bypassed; the screen is woken and YouTube is
launched, and playback becomes visible when the phone is unlocked.

A foreground `ControlService` polls Telegram. Android 10+ blocks background
activity launches unless the app holds `SYSTEM_ALERT_WINDOW` ("Display over other
apps"); the app requests that permission once and **never draws an overlay**.

## Quick start

1. **Create one bot per phone** with [@BotFather](https://t.me/BotFather):
   `/newbot` → name → username → copy the token.
2. **Create a private Telegram group** and add every device bot.
3. For each bot, tell @BotFather `/setprivacy` → **Disable**, then remove and
   re-add it to the group. (Otherwise bots only see commands addressed to them.)
4. Get your numeric user id from [@userinfobot](https://t.me/userinfobot).
5. Install the right APK per phone:
   - Admin: `https://github.com/mitanjan/yt-launcher/releases/download/0.0.3/app-admin-release.apk`
   - Fleet: `https://github.com/mitanjan/yt-launcher/releases/download/0.0.3/app-fleet-release.apk`

   Or build/install over adb:
   ```bash
   ./install.sh admin
   ADB_SERIAL=<SERIAL> ./install.sh fleet
   ```
6. In the app, grant **Display over other apps**, then enter **that phone's bot
   token**, a friendly device id (e.g. `pixel6a-1`), your allowed numeric user
   id(s), and tap **Save** / **Verify Token**. On the admin phone the
   **Overview**, **Devices** and **Activity** tabs show real local state; peer
   ids can be registered under **Devices** for `/play -d` reference.
7. Post commands in the group:
   ```
   /play factorio livestream mitanjan
   /play https://youtu.be/RHEzdwlD-Ns
   /play -d pixel6a-1 never gonna give you up rickroll
   /status
   /help
   ```

Only the numeric user ids you configured can command the fleet. Messages from
other bots are ignored, so devices cannot trigger each other.

## Download & updates

Updates are **one tap**: open the app and press **Update**. There is nothing to
configure — the app checks `update-manifest.json` in this repo, downloads the
APK for its own edition (admin or fleet), verifies the signing certificate, and
starts Android's install confirmation. (Android always requires that final
confirmation tap.)

To publish a new version: bump `versionCode`/`versionName` in
`android/app/build.gradle.kts`, run `./build.sh`, publish both APKs in a GitHub
release, and update `update-manifest.json` with the new version and both APK
URLs (`apkUrl` for admin, `fleetApkUrl` for fleet).

See `android/README.md` for full details.
