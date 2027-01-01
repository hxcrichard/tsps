# TSPS Local for Android

The ARM64 test app hosts one TSPS world at a time on an Android phone. World profiles keep separate settings and player saves in app storage and share one game cache.

## Build

Build from a clean checkout of the Android branch in the fork. Install Git, Node.js 24 with npm, Python 3.11 or newer, JDK 21, Android SDK Platform 35, and Build Tools 35.0.0.

```sh
npm run setup
npm --prefix server run build
PUBLIC_URL=/play GENERATE_SOURCEMAP=false npm --prefix client run build
```

In PowerShell, set `$env:PUBLIC_URL = "/play"` and `$env:GENERATE_SOURCEMAP = "false"` before the client build instead. See [TSPS setup](../../docs/setup.md) for development prerequisites.

Prepare an ARM64 Android Node.js runtime with `node` and its shared libraries in one folder. The test build used the [Termux Node.js LTS package](https://github.com/termux/termux-packages/tree/master/packages/nodejs-lts) 24.24.0-1. Extract the executable and the shared libraries from its ARM64 package and runtime dependencies. Retain library filenames, including versioned aliases, when copying them into that folder. Download [ZXing Core 3.5.3](https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/) separately.

```sh
python play/android/build-apk.py --sdk <sdk-folder> --runtime <node-runtime-folder> --zxing <core-3.5.3.jar> --output <build-folder>
```

The output is `TSPS-Local.apk`. The script creates a local test-signing key in the build folder. Keep that key private and reuse it for your own updates. Android requires the same signing key to install one build over another.

The APK uses the built client and server without a bundled cache. To test, import a separate ZIP containing the matching cache files at the ZIP root. Check `server/target.txt` for the exact version. The archive needs the game data file, the index files, `info.json`, and `keys.json`.

To match the Quest Helper test release, run `node scripts/quest-helper-bridge-setup.mjs` to build the pinned bridge. Pass these three extra options to the APK build:

- `--ndk` points at Android NDK 28.2.13676358.
- `--quest-helper-java` points at an extracted [Termux ARM64 OpenJDK 21](https://github.com/termux/termux-packages/tree/master/packages/openjdk-21) distribution, version 21.0.13.1 for this release. Keep `lib/jvm/java-21-openjdk` and place its shared dependencies and versioned aliases under `lib`.
- `--quest-helper-client` points at the [signed plugin release](https://raw.githubusercontent.com/RSPSApp/tsps-plugins/packages-v1/release.json) saved as `release.json`, and its corresponding `quest-helper.mjs`. Use the manifest's `data.build` commit as the GitHub raw URL ref. The test build used plugin build `56da786ed6a42919f6b768ef66b42107c39b3d4b`, and the client verifies the package hash and release signature before loading it.

## Use

1. Install the APK on an ARM64 phone. You can host and play on the phone without Wi-Fi. To share a world with friends, connect to Wi-Fi before starting the world.
2. Open **TSPS Local**, import the cache if needed, and select **Start world**. Updating from the single-world build keeps its world as the first profile.
3. Select **Play** to open the game. The app uses full-screen mode throughout. Swipe down from the top or up from the bottom to show the system bars temporarily. Use **World settings** from the dashboard to edit the selected profile, even when it is stopped. Settings saved while stopped take effect on the next start. NPC drops and rewards require an imported cache.
4. Share the join link or QR code with a friend on the same Wi-Fi. The join page shows the current world name and a **Play** button. The dashboard shows player names, and the hosting notification shows the world name, player count, and **Stop world**.
5. Under **World profiles**, create a fresh world or copy the selected world's settings. A copied world starts with empty player saves. Switching a running world saves and backs up the old profile before starting the selected one. The app asks before switching when players are online. Rename or delete profiles while hosting is stopped.

Stopping or switching a hosted world writes a ZIP to **Downloads → TSPS Local**. You can also back up a stopped world and restore a ZIP as a new profile. Keep backup files private because they contain your world data and player saves. The same join link works across switches until the phone's Wi-Fi address changes.

**Play** opens the game on the phone's loopback address so Android WebView can run the music player. Friends still join through the Wi-Fi link. TSPS music in a guest browser requires HTTPS or localhost.

## Rewards

Open **World settings → Rewards** from the dashboard with the profile selected. The editor shows grouped
boss tables, supported independent pet sources, clue caskets by tier, and common and unique
pools from Chambers of Xeric, Theatre of Blood, and Tombs of Amascut. Changes apply to future
rolls in that profile. Use **Reset this pool** to restore its defaults. Quantities that scale
with points use multipliers so their scaling still applies. Settings-only copies and backups
include reward overrides.

## Quest Helper

In a build that includes Quest Helper, open the in-game Plugin Hub and enable **Quest Helper**.
Open its sidebar and choose a quest. The app starts the bridge with the world and stops it when
the world stops. The bridge uses the phone's loopback address and needs no desktop connection.
The bundled client plugin can load from the phone when the Plugin Hub is unreachable.
