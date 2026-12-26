<div align="center">

  <img src="docs/logo.svg" width="160" alt="Recompa logo">

  <h1>Recompa</h1>

  **Native ports of your favorite games, in one Android launcher and frontend.**

  <p>
    <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+">
    <img src="https://img.shields.io/badge/Kotlin-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin">
    <img src="https://img.shields.io/badge/Jetpack%20Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose">
    <img src="https://img.shields.io/badge/Status-beta-F97316?style=flat-square" alt="Status: beta">
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-1F3A5F?style=flat-square" alt="License GPL-3.0"></a>
  </p>

  <a href="https://github.com/kalasyan/recompa/releases/latest/download/recompa.apk">
    <img src="https://img.shields.io/badge/Download-APK-F97316?style=for-the-badge&logo=android&logoColor=white" alt="Download APK">
  </a>
  <a href="https://recompa.app/">
    <img src="https://img.shields.io/badge/Website-recompa.app-1F3A5F?style=for-the-badge" alt="Website: recompa.app">
  </a>

</div>

---

## 📖 About

**Recompa** is an Android launcher for **over 1,100 native game ports**: recompilations, decompilations and source ports that run without emulation.

Pick a game, install its port straight from the author's repository, bring your copy of the game from Steam, GOG, your RomM server or a folder on the device, and play. Recompa also has emulators, tools and GPU drivers, can open the apps you already have, and is built for controllers and handhelds like the AYN Thor.

## ✨ Features

- 🎮 **Over 1,100 ports** from PC, Xbox 360, Switch, Xbox, N64, PS2, PS1, GBA, GameCube and more: recompilations, decompilations, source ports and games packaged with an embedded emulator.
- 🧭 **Main menu** with **Ports**, **Tools**, **Drivers** and **Apps**. Open it with START, and choose in Settings whether Recompa opens on it or straight on Ports.
- 🛠 **Tools:** emulators (NetherSX2, Flycast, Azahar, Winlator…), port builders like Peanuts Native, which turns your own copy of a Switch game into an Android app, and handy utilities for handhelds. They install and update like any port.
- 🧪 **GPU drivers** such as Turnip, downloaded to `Download/Recompa/drivers`. Recompa detects your GPU, warns you when a driver isn't made for it and keeps every version you download.
- 📱 **Apps:** add apps you already have installed (Play Store games, emulators, other launchers) with your own cover, and use Recompa as the frontend for everything.
- 🔑 **Accounts and sources:** connect **Steam** (QR code or password with Steam Guard), **GOG**, your own **RomM** server or a **local folder**. Ports of games you own get **Download from Steam**, **Download from GOG**, **Bring from RomM** or **Use from your folder**, which fetch only the files the port needs, straight to your games folder, with pause and resume. When Steam or GOG has a new version of the game, **Update** fetches only what changed.
- ✅ **Library filters:** **You have it** (the game is in one of your accounts or sources), **Ready to play** (port installed and files ready) and **Mali / MediaTek** (ports whose authors say they run well on Mali GPUs).
- 📦 **Collections:** ports that bring several games in one app show each game with its own files and reports.
- 🎨 **Nine styles:** Classic, Shelves, List, Arcade, Mosaic, Showcase, MayStation, CrossBox and Nintenchu. Each one changes the layout of the library, port pages and Settings, not just the colors (Settings → Style).
- 🖥 **Second screen:** on dual-screen handhelds like the AYN Thor, the bottom screen shows the port's page, its gallery and the download queue.
- 🗂 **One page per game:** when a game has several ports, they share one page where you pick which one to install, each with its own ratings.
- 🖼 **Cover art and galleries** on every port, a **Recently added** section, and a UI made for the D-pad and shoulder buttons.
- 🔒 **Verified installs:** every APK's SHA-256 and signature are checked before installing.
- 🧩 **Game files wizard** that checks your ROM or data files and gets them ready.
- 🔄 **Updates** for ports from inside the app: update everything at once, get notified when ports have new versions, read each version's release notes, or go back to an earlier version if an update breaks something.
- 🔔 **New games notification** when ports that run on your device arrive in the catalog, at most once a day.
- ⬆️ **Recompa updates itself:** it tells you when a new version is out (in the app and with a notification), installs it over the current one and shows what's new.
- 📥 **Background downloads:** pause and resume downloads without losing progress, or leave the app while ports download, verify and install. Progress shows as a notification.
- 🔗 **Fork links:** every fork on a port's page opens its repository (GitHub, GitLab, Codeberg or Forgejo/Gitea), so you can see where a port comes from. A **Share** button sends a link to the port's web page.
- 📌 **Link ports you already have:** "I already have it installed" links a port you installed outside Recompa. If it doesn't match the catalog's package or signature, Recompa warns you and won't update it.
- 🔍 **Search and favorites**, both one button away on the gamepad (X and Y).
- 🕹 **Frontend mode:** full screen, and Recompa can be your handheld's home screen.
- 📊 **Compatibility reports:** see how each port runs on other players' devices, and report your own. No GitHub account needed.
- ⭐ **Ratings and bug reports:** rate each version you install from 1 to 5 stars and report bugs from the port's page, no account needed. Stars are kept with a random code per version, and bug reports carry only the device data you choose to include; no IP or identifier is stored.
- 💡 **Suggest a port:** send a repository for the catalog from the library, or when a search finds nothing. Also without a GitHub account.
- 🌍 **Languages:** English, Spanish, French, Portuguese and German, picked in Settings (or in Android's app language settings on Android 13+).

## 📸 Screenshots

<p align="center">
  <img src="docs/screenshots/library.png" width="49%" alt="Library with cover art and platform filters">
  <img src="docs/screenshots/platform.png" width="49%" alt="Nintendo 64 ports">
</p>
<p align="center">
  <img src="docs/screenshots/port.png" width="49%" alt="A port's page">
</p>

### Styles

Pick one in **Settings → Style**. These are six of the nine; MayStation, CrossBox and Nintenchu are on [recompa.app](https://recompa.app/).

<p align="center">
  <img src="docs/screenshots/style-classic.png" width="32%" alt="Classic style">
  <img src="docs/screenshots/style-shelves.png" width="32%" alt="Shelves style">
  <img src="docs/screenshots/style-list.png" width="32%" alt="List style">
</p>
<p align="center">
  <img src="docs/screenshots/style-arcade.png" width="32%" alt="Arcade style">
  <img src="docs/screenshots/style-mosaic.png" width="32%" alt="Mosaic style">
  <img src="docs/screenshots/style-showcase.png" width="32%" alt="Showcase style">
</p>
<p align="center"><sub>Classic · Shelves · List · Arcade · Mosaic · Showcase</sub></p>

### Where to find things

| | |
|---|---|
| <img width="480" src="docs/screenshots/toolbar.png" alt="The suggest and settings buttons at the top of the library"> | **Suggest a port** with the **+** button at the top of the library, and open **Settings** with the gear next to it. |
| <img width="480" src="docs/screenshots/suggest.png" alt="The Suggest a port dialog"> | Paste the port's repository link. No GitHub account needed. |
| <img width="480" src="docs/screenshots/settings.png" alt="The language picker in Settings"> | **Change the language** at the top of Settings: English, Español, Français, Português or Deutsch. |
| <img width="480" src="docs/screenshots/port-link.png" alt="The I already have it installed button on a port's page"> | **Link a port you installed elsewhere** with **I already have it installed**, under the Install button. |
| <img width="480" src="docs/screenshots/report-button.png" alt="The Report how it runs button at the bottom of a port's page"> | **Report how a port runs** from **On other devices**, at the bottom of its page. |
| <img width="480" src="docs/screenshots/report.png" alt="The compatibility report dialog"> | Pick how it runs and send it, also without a GitHub account. |

## 📥 Install

Website and download page: <https://recompa.app/>

1. On your Android device (8.0 or later), open <https://github.com/kalasyan/recompa/releases/latest/download/recompa.apk> and open the downloaded file.
2. Android will ask you to allow installing apps from your browser or file manager. Allow it to install Recompa. If Google Play Protect says it is harmful, tap **More details** and then **Install anyway** (see below).
3. The first time you open Recompa, it explains the permission it needs to install ports.
4. Pick a port, tap **Install** and, if it needs game files, use **Files you need** on its page, or connect Steam, GOG, RomM or a folder in **Settings → Accounts and sources** so Recompa brings them for you.

**About the Play Protect warning:** Play Protect distrusts new apps that are not on Google Play and can install other apps, as any store does. It has not found anything specific in Recompa: you can check by uploading the APK to [VirusTotal](https://www.virustotal.com/). Since 0.3.0 Recompa no longer asks to see every installed app (`QUERY_ALL_PACKAGES`), one of the things that made Play Protect suspicious. Its code is public, it is always signed with the same key, and the warning fades as more people install it.

Recompa tells you when a new version is out and updates itself from inside the app.

Only stable versions are published. See [RELEASING.md](RELEASING.md) for how they are made.

## 🔒 Privacy

Recompa collects nothing about your sign-ins: you sign in with Steam and GOG themselves, and what you type goes straight to them. Recompa only keeps on your device, encrypted, the token that keeps your account linked.

## 💬 Feedback

- **Problems with a port:** use **Report how it runs** on its page in Recompa. Reports go to this repository's issues, with or without a GitHub account.
- **A port missing from the catalog:** use **Suggest a port** in the library, or open a [port suggestion](https://github.com/kalasyan/recompa/issues/new?template=port.yml).
- **Problems with Recompa itself:** open an [issue](https://github.com/kalasyan/recompa/issues).

## 🤖 Use of AI

This project was built with the help of AI tools (Claude, by Anthropic) for research, design and part of the code.

## ⚖️ Legal notice

Recompa does not include or host games, ROMs, ISOs or any other copyrighted files; it only downloads the ones you already have in your own accounts or servers. Each port needs a legitimate copy of the original game. Ports belong to their authors and are downloaded from their own repositories.

Recompa is not affiliated with or endorsed by Nintendo, Sega, Sony, Microsoft or any game publisher or developer. All trademarks belong to their respective owners.

## 📄 License

[GPL-3.0](LICENSE).
