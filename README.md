# YouTubeLauncher

Remote-controlled YouTube player for a fleet of Android phones. Send a YouTube
link or a search string as a message in a private Telegram group; each phone
plays it using the app's existing unlocked/locked playback flows.

There is **no backend, no cloud account, no VPN and no port forwarding**.
Each phone has its own Telegram bot token and reads its own message queue
directly from `api.telegram.org` over outbound HTTPS.

```
Private Telegram group
   ├── /play https://youtu.be/...        every phone plays
   ├── /play -d pixel6a-1 some query     only that phone plays
   └── /status                           each phone posts its status here

phone bot 1 ──getUpdates──▶ Telegram   phone app 1
phone bot 2 ──getUpdates──▶ Telegram   phone app 2
...
```

## Layout

```
.
├── android/                  # Android/Gradle project
│   ├── app/                  # app module (UI, a11y service, Telegram client, player)
│   ├── bootstrap/            # installer APK embedding the app
│   ├── install.sh            # build/install via adb
│   ├── build-bootstrap.sh    # build the end-user installer
│   ├── unrestrict.sh         # enable the accessibility service
│   ├── README.md             # app + Telegram setup and usage
│   └── README-BYPASS.md      # restricted-settings / Play Protect notes
├── install.sh                # root wrappers
├── build-bootstrap.sh
└── unrestrict.sh
```

## Quick start

1. **Create one bot per phone** with [@BotFather](https://t.me/BotFather):
   `/newbot` → name → username → copy the token.
2. **Create a private Telegram group** and add every device bot.
3. For each bot, tell @BotFather `/setprivacy` → **Disable**, then remove and
   re-add it to the group. (Otherwise bots only see commands addressed to them.)
4. Get your numeric user id from [@userinfobot](https://t.me/userinfobot).
5. Install the app on each phone:
   ```bash
   ./install.sh
   ./build-bootstrap.sh
   ```
6. In each phone's app, enter **that phone's bot token**, a friendly device id
   (e.g. `pixel6a-1`), your allowed user id(s), and the poll interval. Tap
   **Save Telegram settings**, then **Test bot token**. Enable the accessibility
   service (`./unrestrict.sh` does this over adb).
7. Post commands in the group:
   ```
   /play factorio livestream mitanjan
   /play https://youtu.be/RHEzdwlD-Ns
   /play -d pixel6a-1 never gonna give you up rickroll
   /status
   /help
   ```

A YouTube link or bare 11-character video id plays that exact video. Any other
text is a search query: the app opens YouTube, taps Search, types the query,
submits it, and taps the first video result. With a PIN/pattern keyguard, the
result is resolved over HTTPS and played in the app's own show-when-locked
`PlayerActivity`.

Only the numeric user ids you configured can command the fleet. Messages from
other bots are ignored, so devices cannot trigger each other.

## Download & updates

For the **first install**, install the **bootstrap** APK from GitHub Releases
(not the plain app APK) so Android 13+ restricted settings do not hide the
accessibility toggle:

```text
https://github.com/mitanjan/yt-launcher/releases/download/0.0.1/bootstrap-release.apk
```

After that, updates are **one tap**: open the app and press **Update**. There is
nothing to configure — the app checks `update-manifest.json` in this repo,
downloads the APK, verifies that it is signed with the same certificate as the
installed app, and launches Android's install confirmation. (Android always
requires that final confirmation tap.)

To publish a new version: bump `versionCode`/`versionName` in
`android/app/build.gradle.kts`, rebuild with `./build-bootstrap.sh`, update
`update-manifest.json` with the new version and the release's `app-release.apk`
URL, then publish the GitHub release with both APKs.

See `android/README.md` for full details.
