# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this repo is

A fork (`govindkailas/streambert-tv`) of the upstream Electron app `truelockmc/streambert`. The fork's addition is a Capacitor Android wrapper (`android/`, `capacitor.config.json`) for sideloading onto Fire TV / Android TV, plus a GitHub Actions workflow that rebuilds the APK. Almost all application code is upstream; keep fork-specific changes small so upstream syncs stay easy.

## Commands

There is no lint setup and no JS test suite. The only tests are the stock Capacitor Android template tests under `android/app/src/{test,androidTest}`.

```bash
npm install
npm run build        # vite build -> dist/
npm run dev          # vite build --watch (no dev server; reload Electron to pick up changes)
npm start            # vite build && electron .
npm run dist:linux   # also dist:win, dist:mac, dist:deb, dist:rpm, dist:arch, dist:appimage, dist (all)
```

`dist:*` scripts set `ELECTRON_DIST=1`, which makes terser drop `console.*` and `debugger` (see `vite.config.js`). Use `npm start` / `npm run build` when you need logs.

Android / Fire TV:

```bash
npm run build
npx capacitor sync android                      # copies dist/ into android/app/src/main/assets/public
cd android && ./gradlew assembleDebug --no-daemon
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

The README and CI call the APK `streambert-tv.apk`; that name comes only from a `mv` in CI. Gradle itself outputs `app-debug.apk`.

Electron runtime env var: `STREAMBERT_LOW_RAM` defaults to `1` (caps V8 heap, disk cache and renderer count). Set it to `0` to turn this off.

## Architecture

**Electron main process.** `index.js` handles window and session setup, the ad/tracker blocklist (`BLOCKED_HOSTS`, which feeds `src/ipc/blockStats.js`), m3u8 and subtitle request interception, the PiP/popout window and app lifecycle. Domain IPC handlers live in `src/ipc/*.js` as CommonJS modules, and each one exposes a `register(...)`-style function:
- `downloads.js`: runs the external `vid-dl` downloader, tracks downloads, and handles file/cache/reset operations
- `player.js`: window controls, external player, in-app updater, video progress queries
- `hianime.js`: anime stream resolution (scraping)
- `storage.js`: secure store (OS keychain) for the TMDB key, and scheduled backups
- `subtitles.js`, `discordRpc.js`, `siteTweaks.js` (per-site injection rules), `blockStats.js`

electron-builder packages only `dist/`, `src/ipc/`, `index.js`, `preload.js` and `package.json` (the `build.files` list in `package.json`). A new main-process file outside those paths must be added to that list.

**Bridge.** `preload.js` exposes `window.electron` through `contextBridge`. `popout-preload.js` exposes `window.electronPopout` for the PiP window. Adding a main-process feature takes three steps: `ipcMain.handle` in a `src/ipc` module, a wrapper in `preload.js`, and then a `window.electron.*` call in the renderer.

**Renderer.** React 18, built with Vite and `base: "./"` so it loads from `file://`. It has no router. `src/App.jsx` holds the top-level state, and a `page` string (`home | movie | tv | history | settings | downloads`) switches between lazy-loaded pages in `src/pages/`. `vite.config.js` `manualChunks` splits the large pages into separate bundles.
- Playback embeds third-party player sites in Electron `<webview>` tags (in `MoviePage`, `TVPage` and `TrailerModal`). Sources are defined in `PLAYER_SOURCES` in `src/utils/api.js`, with per-source flags such as `idType`, `cleanUserAgent`, `supportsProgress` and `async`. Read those flags through the helper functions (`sourceNeedsImdb`, `sourceSupportsProgress`, etc.).
- Metadata comes from TMDB (`tmdbFetch` in `src/utils/api.js`). Anime is detected and enriched from AniList.
- Persistence: `src/utils/storage.js` wraps `localStorage` with a `streambert_` prefix. Every key should be registered in `STORAGE_KEYS`. Legacy key migrations (AllManga → HiAnime) happen inside `storage.get`. Secrets go through `secureStorage`, which uses IPC.
- Gamepad/TV navigation: `useGamepadNav`, `gamepadSpatialNav` and `gamepad.js` handle the app UI. `playerGamepadScript.js` is injected into the `<webview>` player.
- i18n: i18next, with translations in `src/locales/<code>/translation.json`. A language only takes effect after it is added to both `UI_LANGUAGES` and `resources` in `src/i18n.js`. Translations are managed on Weblate.

**Android wrapper caveat.** The Capacitor build packages the same `dist/` into a plain Android WebView (`MainActivity` is a bare `BridgeActivity`). There is no `window.electron` and no `<webview>` tag there, so anything that depends on IPC does not work on Android: downloads, secure store, stream interception, embedded players. No Capacitor-specific code path exists in `src/` yet. Renderer code reaches the bridge as `window.electron?.…` in many places, so guard any new bridge usage the same way.

## CI (`.github/workflows/`)

- `sync-upstream.yml` is the only workflow. It runs weekly or on manual dispatch with a `force` input. When `main` is behind `upstream/main`, or `force` is set, it merges upstream, builds (Node 24 and JDK 21), runs `capacitor sync`, runs `./gradlew assembleDebug` from `android/`, pushes the merge to `main` and publishes a GitHub Release `v<version>` with `streambert-tv.apk` attached.
- Upstream's CI (`build.yml`, `codeql.yml`) is deleted on purpose. The merge step removes any upstream workflow files again and resolves modify/delete conflicts on them. A conflict anywhere else fails the run, and it has to be resolved locally.
- `GITHUB_TOKEN` cannot push commits that touch `.github/workflows/`. If upstream edits its CI, the push fails unless a `SYNC_PAT` secret (with workflow scope) exists, which checkout prefers when it is set.
- Versioning: CI leaves `package.json` alone, so upstream version bumps never conflict. The APK gets `versionName` `<package.json version>-tv.<run_number>` and `versionCode` `<run_number>`, passed as `-PversionName`/`-PversionCode` and read in `android/app/build.gradle` (local builds default to `1.0`/`1`).

## Contribution rules (from CONTRIBUTING.md, upstream)

- Keep changes focused and minimal, follow the existing style, and keep comments short.
- Upstream does not accept commits authored or co-authored by AI agent accounts. If a change is meant to go upstream, leave out AI co-author trailers and disclose AI assistance in the PR description instead.
