# Recompa: making an Android port ready for the catalog

You are helping the developer of an Android port of a game (a recompilation,
decompilation, source port or embedded emulator), of a collection of games in
one APK, or of a tool such as an emulator or an on-device port builder, get it into
[Recompa](https://recompa.app), an Android app that installs and updates
native game ports and helps players set up the game files they own.

Read this whole file first, then follow **Your task** at the end. Ask the
developer before guessing anything you cannot find in the repository (above
all: which game versions the port accepts and their SHA-1 hashes).

Human-readable guide: https://recompa.app/sdk/
JSON schema: https://recompa.app/schema/recompa.json

## How Recompa finds a port

1. The GitHub repository has the topic `recompa`.
2. Its latest GitHub release has an APK (or a ZIP with an APK inside) and a
   `recompa.json` file, either:
   - as a **release asset** named exactly `recompa.json` (preferred: easy to
     update without rebuilding), or
   - **inside the APK** at `assets/recompa.json` (in an Android project:
     `app/src/main/assets/recompa.json`).
3. Recompa checks it every few hours and its maintainer approves it. From then
   on every new release is picked up automatically, and the port's description
   and required files follow the `recompa.json` of the latest release.

A release must **never** contain games, ROMs, ISOs or other copyrighted files
(`.iso .z64 .n64 .v64 .sfc .smc .xex .xiso .wbfs .rvz .nsp .xci .cia .3ds .chd .cso`).
Repositories that ship them are turned down.

## The `recompa.json` file

UTF-8 JSON, at most 256 KB. Example:

```json
{
  "$schema": "https://recompa.app/schema/recompa.json",
  "format": 1,
  "name": "Zelda 64: Recompiled",
  "game": "The Legend of Zelda: Majora's Mask",
  "original_platform": "n64",
  "type": "recomp",
  "upstream": "https://github.com/Zelda64Recomp/Zelda64Recomp",
  "license": "GPL-3.0",
  "description": "Native recompilation of Majora's Mask. Needs your N64 ROM.",
  "genres": ["adventure"],
  "dual_screen": false,
  "asset_pattern": "(?i)\\.apk$",
  "assets": [{
    "id": "rom",
    "label": "Majora's Mask ROM (N64)",
    "accepted": [
      { "sha1": "d6133ace5afaa0882cf214cf88daba39e266c078", "label": "USA 1.0", "format": "z64" }
    ],
    "convert_from": ["v64", "n64"],
    "delivery": { "mode": "in_app_picker" },
    "instructions_md": "Pick the ROM when the game asks for it on first launch."
  }]
}
```

### What the app is: `kind`

Pick the one that fits; the required fields depend on it.

| `kind` | For | Required |
| --- | --- | --- |
| `port` (default, can be left out) | An APK that plays **one game**. | `format`, `game`, `original_platform`, `type` |
| `collection` | One APK that plays **several games** (a pack, an engine with built-in titles). List them in `games` (at least two): `{ "id": "lowercase-id", "name": "Game name", "original_platform": "…", "assets": [ … ] }`. | `format`, `type`, `games` |
| `emulator` | An **emulator** for one or more systems. No `game`: say which systems in `systems`, e.g. `["ps2"]`. | `format`, `systems` |
| `port-builder` | An app that **builds or recompiles games on the device** from the player's own copy, for one or more systems (it is not a port of one game). | `format`, `systems` |

Do not describe a tool as a port of the one game it happens to support today:
use `emulator` or `port-builder` and list its `systems`. Emulators and port
builders show up in Recompa's *Emulators* section; only their `description`
follows the file (they have no `assets`). `developer` (who makes it) is optional
for them.

Example for a port builder:

```json
{
  "$schema": "https://recompa.app/schema/recompa.json",
  "format": 1,
  "kind": "port-builder",
  "name": "Vita Native",
  "systems": ["psvita"],
  "description": "Builds compatible PS Vita games into native Android apps on the device, from your own files."
}
```

### Fields

`description` and `assets` are what players see. No fields other than the ones
below are allowed (the file is rejected).

| Field | Meaning |
| --- | --- |
| `format` | Always `1`. |
| `kind` | `port` (default), `collection`, `emulator` or `port-builder` (see above). |
| `systems` | `emulator` and `port-builder` only: the platform ids it plays, e.g. `["psvita"]`. |
| `games` | `collection` only: the games, see above. |
| `developer` | `emulator` and `port-builder`: who makes it. |
| `name` | The port's own name, e.g. `"Zelda 64: Recompiled"`. Defaults to the game's. |
| `game` | The original game's full name. |
| `sort_name` | Only if alphabetical order by `game` is wrong (e.g. `"Zelda"`). Leading articles are already ignored. |
| `original_platform` | Platform id of the catalog: `n64`, `snes`, `nes`, `gb`, `gba`, `ds`, `3ds`, `switch`, `ps1`, `ps2`, `psp`, `gamecube`, `wii`, `xbox`, `xbox360`, `dreamcast`, `saturn`, `genesis`, `arcade`, `pc`, `dos`… The full list is the `platforms` array of https://recompa.app/index.json. If the platform is missing, use the closest one and tell the developer. |
| `type` | `recomp` (machine code translated to C), `decomp` (hand-written decompilation), `source-port` (official source or reimplemented engine), `emulator` (an emulator packaged for one game). |
| `upstream` | URL of the original project the port comes from. |
| `license` | SPDX id of the port's license. |
| `description` | One or two plain sentences for players: what it is and what it needs. Any language; Recompa translates it. No marketing, no Markdown. |
| `genres` | Any of `action adventure platform shooter rpg fighting racing sports strategy simulation puzzle horror arcade music`. Optional (Recompa reads them from IGDB). |
| `dual_screen` | `true` if the port uses a second screen on dual-screen handhelds (AYN Thor, Retroid Pocket Duo…). |
| `asset_pattern` | Regex matched against the release's asset names to pick the APK, when there is more than one file. If several APKs differ only by ABI (`-arm64-v8a`, `-armeabi-v7a`…), a pattern matching all of them is fine: Recompa picks the right one per device. |
| `assets` | The files the port asks the player for (see below). Leave it out if the port needs nothing. |

Never put `id`, `package`, `signer_sha256`, `abi`, `min_sdk`, `verified`,
`official`, `hidden`, `channel` or `repo` in the file: Recompa reads them from
the APK or decides them itself, and ignores them here.

### Assets

Each entry of `assets` is one file the player must provide:

| Field | Meaning |
| --- | --- |
| `id` | Lowercase id, `[a-z0-9_-]+`, unique in the file, e.g. `rom`, `iso`, `data`. |
| `label` | What the player is asked for, e.g. `"Majora's Mask ROM (N64)"`. |
| `accepted` | Every exact dump the port works with: `{ "sha1": "<40 lowercase hex>", "label": "<region and revision>", "format": "<extension>" }`. Recompa only accepts files with one of these SHA-1s, so they must be right. |
| `convert_from` | N64 only: `["v64", "n64"]` if Recompa may byte-swap those dumps to `.z64` before checking. |
| `strip_copier_header` | SNES only: `true` if the port drops a 512-byte copier header. |
| `zip_ok` | `false` if the file can't be picked from inside a ZIP. Default `true`. |
| `manual` | `true` for things the player sets up by hand (a whole folder, a Steam install): Recompa only shows `instructions_md`. |
| `delivery` | How the file reaches the port. `{"mode": "in_app_picker"}`: the port opens Android's file picker and the player chooses the file Recompa prepared. `{"mode": "shared_folder", "path": "/sdcard/MyPort", "filename": "rom.z64"}`: Recompa copies it into a folder the port reads. `{"mode": "intent"}`: Recompa shares it to the port with an Android intent. |
| `instructions_md` | Short Markdown shown with the asset, when the player needs to do something specific. |

How to get the SHA-1s: from the port's own code (many ports check the ROM hash
at startup), from its README, from No-Intro / Redump databases, or by asking the
developer to run `sha1sum` (Linux), `shasum -a 1` (macOS) or
`certutil -hashfile file SHA1` (Windows) on their dumps. Never invent one.

Check the file before publishing it:

```sh
pipx run check-jsonschema --schemafile https://recompa.app/schema/recompa.json recompa.json
```

(or `pip install check-jsonschema` and run `check-jsonschema` with the same arguments).

## Publishing it with every release

If the project releases with GitHub Actions, attach the file to the release
next to the APK. For example, with `softprops/action-gh-release`:

```yaml
- uses: softprops/action-gh-release@v2
  with:
    files: |
      app/build/outputs/apk/release/*.apk
      recompa.json
```

Or with the GitHub CLI: `gh release upload <tag> recompa.json`.

Alternatively, keep it in `app/src/main/assets/recompa.json` so it ships inside
the APK.

## Signing

Recompa trusts the first signing key it sees for a port and warns players when
it changes. Sign every release with the same release key; never publish debug-
signed APKs.

## The badge

For the README, linking to the port's page once it is in the catalog
(`<port-id>` is the id Recompa gives it, usually the game's name in kebab case):

```md
[![Available on Recompa](https://recompa.app/badge-en.svg)](https://recompa.app/port/<port-id>/)
```

(`badge.svg` is the Spanish version.)

## The `recompa-sdk` library

A small Android library (Apache-2.0, no dependencies, minSdk 24) lets a port
receive the game file the player already checked in Recompa, with no file
picker: when Recompa opens the port, or with a "Pick with Recompa" button.
It is optional: `recompa.json` and `delivery.mode` work without it. Add it only
if the developer wants it, and follow its README
(https://github.com/kalasyan/recompa-sdk#readme) instead of implementing the
protocol by hand. The asset id it asks for is the `id` of the entry in `assets`;
in a collection, a game's file is `<game id>-<asset id>` (for example `mm-rom`).

```kotlin
// settings.gradle.kts, in dependencyResolutionManagement.repositories
maven("https://jitpack.io")

// app/build.gradle.kts
implementation("com.github.kalasyan:recompa-sdk:0.1.0")
```

## Your task

1. Look at the repository: is it a port of one game, a collection, an emulator
   or a port builder (`kind`)? Then the game(s) or systems, the original
   platform, how it is built and released, how it loads the game files (file
   picker, folder, hash check), and its license.
2. Write `recompa.json` at the repository root (or in
   `app/src/main/assets/`, if the developer prefers it inside the APK) with
   every field you can fill reliably. Ask the developer for anything unknown,
   above all the accepted dumps and their SHA-1s.
3. Validate it against the schema.
4. Make the release process publish it with every release (workflow change or
   a note in the release instructions).
5. Tell the developer to add the `recompa` topic to the GitHub repository and
   to publish a release, and offer to add the badge to the README.
