# AGENTS.md — Lunar Launcher for Android TV / NVIDIA Shield

This document gives any coding agent full context on **Lunar Launcher** (`dev.lunar.launcher`), its relationship to **Lunar 3.3 (webOS)** and the Lunar ecosystem (`lunar-webos`, `lunar-keyboard`, `lunar-link`), the target NVIDIA Shield hardware, visual/motion standards, and hard-won performance and Android TV gotchas.

---

## 1. Product Vision & Ecosystem

- **Goal:** Replace Projectivy Launcher on Vincent's NVIDIA Shield with **Lunar Launcher** — the Android TV counterpart to **Lunar 3.3** (`/home/vincent/Work/lunar-webos`).
- **Sibling Repositories:**
  - `/home/vincent/Work/lunar-webos` — Lunar 3.3 webOS launcher (canonical visual & motion reference).
  - `/home/vincent/Work/lunar-keyboard` — standalone Android TV keyboard app (not bundled in Lunar Launcher).
  - `/home/vincent/Work/lunar-link` — companion service that (together with the webOS pointer bridge) provides LG Magic Remote pointer passthrough and cursor visibility packets (`LC` on UDP port `27184`).
- **Design Reference:** Treat `/home/vincent/Work/lunar-webos/native/lunar/src/` as the canonical visual & motion reference whenever tuning feel, glass, lighting, or layouts:
  - `anim.rs` & `tile_motion.rs` — analytical damped-harmonic `Spring`, directional tile stretch on arrival, row-end rubber-band pull, press squash, bounce lift.
  - `liquid.rs` — top-right liquid glass `Bead` handover, merging `BridgeDrop`, edge bump, droplet icon offset.
  - `shaders.rs` — `TILE_FRAGMENT` (top-left rest light on icons, focus lift gloss, cursor spotlight/parallax, specular rim), `SHINE_FRAGMENT` (dock top-edge sliding shine), `BAR_MIDDLE_FRAGMENT` / `BAR_RIM_FRAGMENT` / `GLOSS_FRAGMENT` (liquid glass refraction & chromatic blue/pink rims).
  - `settings_screen.rs` — fullscreen blurred-veil two-column master/detail Settings Theater with bouncy silver-white focus capsules, hover glow & text parallax, 4-column Wallpaper grid, and 6-column App Picker/Reorder grid.
- **Scope:**
  - **No webOS-style Control Panel / HDMI Inputs / Live TV tuner.** Keep the Home screen serene and minimal: Clock + Date top-left, **All Apps** + **Settings** liquid beads top-right, and customizable content rows below.
  - **Default Layout:** Row 1 = Favorite Apps in a Liquid Glass Dock; Row 2 = **Jellyfin · Now Watching** (Continue Watching / Next Up for TV shows & movies).
  - **Full Customizability:** Users can add, reorder, hide, or delete unlimited rows — multiple Apps rows (custom selection or All Apps, optional Glass Dock), per-provider Android TV Channel rows, and **Mixed Suggestions rows** blending multiple providers/channels (`Recent`, `Interleaved`, or `Grouped`, with optional provider badges), plus per-row aspect ratio, card size, max items, progress bars, wallpapers, glass style, focus bounce, and clock/label toggles.

---

## 2. Pointer Passthrough (Lunar Link) & Input Rules

Lunar Launcher is designed first-class for both **Shield D-pad** AND Vincent's LG Magic Remote network pointer bridge, provided through **Lunar Link** and the webOS side (`/home/vincent/Work/lunar-webos/tools/tv/shield-pointer.py`, `shield_uhid.c`, `shield-pointer.sh`, managed via Lunar webOS `Settings > TV > Shield pointer`; companion repo at `/home/vincent/Work/lunar-link`):

- **How the bridge works:** When the configured Shield HDMI input (`shieldPointerHdmi`, default `com.webos.app.hdmi3`) is active, the TV grabs the Magic Remote and streams UDP packets (port `27183`) to `/data/local/tmp/shield-uhid` on the Shield (auto-bootstrapped via ADB over port `5555` if needed). `shield-uhid` injects a virtual Linux kernel HID composite device (`/dev/uhid`, `"LG Magic Remote Bridge"`, `udp/lg-magic-remote`) providing standard relative mouse (`BTN_LEFT`, `dx`, `dy`, vertical scroll wheel `AXIS_VSCROLL`), D-pad arrows + Enter, and Consumer `AC Back` (`0x0224`), `AC Home` (`0x0223` from LG Home Hub key `1023`), and media keys.
- **Cursor visibility:** `LunarLinkCursorListener.kt` binds UDP port `27184` and listens for `LC` visibility packets from Lunar Link so the Android pointer cursor mirrors the TV's cursor show/hide state.
- **Hardware quirks to always respect:**
  - **Left click (`BTN_LEFT`) only** — both `BTN_LEFT` and `KEY_ENTER` (when pointer is active) emit mouse bit `0x01`. **No right-click or middle-click.**
  - **600 ms watchdog** (`WATCHDOG_TIMEOUT_MS`) releases any held button/key/consumer usage if idle. Keep long-press context menu thresholds at **≤450 ms**, AND always provide direct clickable UI/hover affordances (like row hover `Edit` pills and the Settings Theater) so nothing strictly requires long-press.
  - **Shield Home key (`AC Home` / `KEYCODE_HOME`)** is forwarded from the LG remote when `shieldPointerHomeKey` is enabled, so `MainActivity` (`CATEGORY_HOME`, `singleTask`) handles returning cleanly to Lunar Launcher. Lunar Launcher is set as the system default Home activity via `cmd package set-home-activity dev.lunar.launcher/.MainActivity` (done by the installer in `lunar-webos`). `HomeAccessibilityService` is an optional APK-install-only fallback for devices without ADB where the stock launcher cannot be replaced; the Settings row for it is hidden when Lunar Launcher is already the default Home.
  - **Scroll-jitter guard (`PointerGuard`):** Always suppress synthetic `PointerEventType.Enter` events within ~180 ms of scrolling unless the cursor physically moved (`> 4 px`), so scrolling never fights a stationary cursor.
  - **Mouse UX expectations:** Instant hover-to-focus, cursor-tracked 3D tilt & radial specular glare + subtle content parallax, smooth mouse wheel vertical scrolling everywhere (Home, All Apps, Settings), hover-revealed `<` / `>` chevrons on horizontally overflowing rows, and drag-cancel threshold (`~14 px`) so horizontal drags never trigger accidental clicks.
- **D-pad UX expectations:**
  - Home must focus Row 0 Tile 0 automatically on cold launch so D-pad works immediately without pointer interaction.
  - Explicit `DPAD_UP` from Row 0 focuses `TopLiquidPills`; explicit `DPAD_DOWN` from `TopLiquidPills` returns to Row 0 and clears any top-pill hover/focus label.
  - Settings list pages MUST stay strictly 1D vertical (`left`/`right` clamped to `FocusRequester.Cancel` on rows, `up`/`down` clamped at ends) with per-page focus memory across push/pop so focus never wanders or gets lost.

---

## 3. Target Device, Toolchain & Deploy Workflow

- **Device:** NVIDIA `SHIELD Android TV` (`sif` — 2019 Tube), wireless ADB at `192.168.3.45:5555`.
- **OS / ABI / Display:**
  - **Android 11 (API 30)** — `RenderEffect.createBlurEffect` is API 31+ and **NOT available**. Liquid Glass MUST keep using pre-blurred backdrop bitmaps (`BackdropBlurCache` + screen-aligned crop in `LiquidGlassSurface`).
  - **32-bit `armeabi-v7a`** (keep dependencies pure Kotlin/JVM or ensure `armeabi-v7a` support if ever adding native libs).
  - Physical 4K panel with **1920×1080 (`xhdpi`, density `2.0` → `960×540 dp`)** UI override.
  - Device locale is **German (`de_DE`)**.
- **Local Build Toolchain (do NOT use system OpenJDK 27 — Gradle/AGP requires JDK 21):**
  ```bash
  export JAVA_HOME="$HOME/.local/jdks/jdk-21"
  export ANDROID_HOME="$HOME/Android/Sdk"
  export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
  ```
- **Versioning & Signing:**
  - Pass `-PversionName=1.2.3 -PversionCode=42` to override defaults (`"0.2.1"` / `1`).
  - Release signing reads `LUNAR_KEYSTORE_PATH`, `LUNAR_KEYSTORE_PASSWORD`, `LUNAR_KEY_ALIAS`, `LUNAR_KEY_PASSWORD`; `deploy_shield.sh` auto-loads `~/.config/lunar/keystore.env` when those are unset so local deploys can update release-signed installs, and falls back to the local debug keystore only if no release keystore is configured.
  - `deploy_shield.sh` sets `-PversionCode` to one higher than the version installed on the Shield (queried over ADB) so local builds always upgrade cleanly instead of failing with `INSTALL_FAILED_VERSION_DOWNGRADE`.
- **One-Command Build & Deploy:**
  ```bash
  ./deploy_shield.sh                 # build + install + launch
  ./deploy_shield.sh uninstall       # restore backup Home first, then pm uninstall Lunar
  ./deploy_shield.sh restore-home    # recover a black screen (enable + select backup Home)
  ```
  `deploy` builds the **R8-minified, non-debuggable release APK** (`app/build/outputs/apk/release/app-release.apk`), installs it to `192.168.3.45:5555`, grants `android.permission.READ_TV_LISTINGS`, and launches `dev.lunar.launcher/.MainActivity`.
- **Launcher Safety Rule:** Never disable Projectivy (`com.spocky.projengmenu`) or stock launcher (`com.google.android.tvlauncher`) via ADB unless the user explicitly asks. Never uninstall Lunar Launcher while it is the only enabled HOME app: the installer, `deploy_shield.sh uninstall`, and in-app System → Uninstall Lunar Launcher all enable/select a backup Home launcher and verify it **before** removing Lunar; the installer also keeps a backup Home launcher enabled during install.

---

## 4. Locked 60 FPS Performance Standards (Non-Negotiable)

Verified live baseline on Shield (`adb shell dumpsys gfxinfo dev.lunar.launcher` across 656 animated frames):
**0.00% jank · 9 ms P50 · 11 ms P99 · 3 ms GPU · 0 missed Vsyncs.**

Maintain these rules on every change:
1. **Always test & ship the R8 release build (`assembleRelease`)** — unoptimized Compose debug builds drop to ~25–35 fps on Tegra X1+. Keep `@Serializable` models in `dev.lunar.launcher.model.**` preserved in `app/proguard-rules.pro`.
2. **Zero recompositions during animations or cursor movement:**
   - Never read `LunarSpring`, `animate*AsState`, `PointerGlowState`, or dock `shine` inside composition. Read them ONLY inside `graphicsLayer { ... }` or `drawWithContent { ... }` lambdas.
   - Wrap `LazyListState` checks (`firstVisibleItemIndex`, `canScrollBackward`, `canScrollForward`) in `derivedStateOf { ... }`.
   - Use plain non-snapshot holder refs (`BoundsRef`, `IntArray`, etc.) for `onGloballyPositioned` coordinates — never `mutableStateOf` written on every layout pass.
3. **Zero per-frame draw allocations:**
   - Cache `Path` and `Brush` objects in `drawWithCache` / `CardDrawCache` / `remember` (rebuild only on size or style change).
   - Use `FilterQuality.Low` when blitting pre-blurred backdrop bitmaps.
   - Use `AsyncImage` (not `SubcomposeAsyncImage`) for media cards.
   - Park `withFrameNanos` loops (`rememberFrameTimeSec`) whenever all springs settle (0% idle CPU); tick the clock only on minute boundaries.
4. **Never block the Main thread:**
   - Decode & downscale app banners (`≤320×180`) and icons (`≤128×128`) to `ImageBitmap` on `Dispatchers.IO` inside `AppRepository`.
   - Generate wallpaper blur plates (`glassBackdrop`, `veilBackdrop`) on `Dispatchers.Default` inside `BackdropBlurCache`.
5. **Verify visually & quantitatively on Shield after UI changes:**
   - Frame timing check: `adb -s 192.168.3.45:5555 shell dumpsys gfxinfo dev.lunar.launcher reset` → exercise animations → `dumpsys gfxinfo dev.lunar.launcher`.
   - Visual check: `adb -s 192.168.3.45:5555 exec-out screencap -p > /tmp/shield.png` (wake screen with `input keyevent KEYCODE_WAKEUP` first if display is off).

---

## 5. Android TV `TvProvider` & Jellyfin Gotchas

- **Permissions:** Requires `android.permission.READ_TV_LISTINGS` (runtime dangerous permission) + `com.android.providers.tv.permission.READ_EPG_DATA` (normal).
- **CRITICAL `TvProvider` rule:** Without system-privileged `ACCESS_ALL_EPG_DATA`, `com.android.providers.tv/.TvProvider` **rejects any non-null `selection` argument**. Always query `Channels.CONTENT_URI`, `PreviewPrograms.CONTENT_URI`, and `WatchNextPrograms.CONTENT_URI` with `selection = null, selectionArgs = null` and filter in Kotlin memory.
- **Localized Jellyfin channels:** On this Shield (`de_DE`), Jellyfin (`org.jellyfin.androidtv`) publishes 5 channels including **`Als Nächstes`** (Next Up) alongside `watch_next_program`. Keep localized continue-watching matchers (`next up`, `continue`, `watching`, `resume`, `als nächstes`, `weiterschauen`, `fortsetzen`, `aktuell`, `jetzt`) in `TvChannelRepository.kt`, deduplicated cleanly.
- **Poster art fallback:** Some `TvProvider` entries have failing or null `posterArtUri` with valid `thumbnailUri` (or vice versa). `MediaCard.kt` retries `thumbnailUri` on Coil error before falling back to the monogram.

---

## 6. Key Codebase Map (`app/src/main/java/dev/lunar/launcher/`)

| Area | Files | Notes |
|---|---|---|
| Entry & Lifecycle | `MainActivity.kt`, `MainViewModel.kt`, `service/HomeAccessibilityService.kt` | Immersive fullscreen, permission flow, optional APK-only Home-key Accessibility fallback |
| Models & Persistence | `model/HomeModels.kt`, `data/ConfigRepository.kt` | `@Serializable` config persisted atomically to `filesDir/lunar_launcher_config.json` |
| Apps & TV Channels | `data/AppRepository.kt`, `data/TvChannelRepository.kt` | IO-thread `ImageBitmap` decoding, `ContentObserver` auto-refresh, mixed-row merge strategies |
| Lunar Motion | `ui/motion/LunarMotion.kt` | `LunarSpring`, `TileMotionState`, `BeadMotionState`, `BridgeDropState`, `rememberFrameTimeSec` |
| Liquid Glass | `ui/glass/BackdropBlurCache.kt`, `LiquidGlassSurface.kt`, `GlassImages.kt` | Pre-blurred glass/veil plates, cached `SHINE_FRAGMENT`, chromatic rims; top highlight line gated off circles to prevent 12 o'clock dot artifact |
| Interactive Components | `ui/components/LunarInteractiveCard.kt`, `TopLiquidPills.kt`, `AppTile.kt`, `MediaCard.kt`, `GlassPillButton.kt` | `TILE_FRAGMENT` lighting, cursor tilt/glare/parallax, centered per-tile dock labels, liquid bead handover |
| Home & Overlays | `ui/home/HomeScreen.kt`, `HomeRow.kt`, `LunarLinkCursorListener.kt`, `ui/overlays/AllAppsOverlay.kt`, `ContextMenuOverlay.kt` | Symmetric 6-tile dock (`44dp` outer, `20dp` inner, `124dp` tile, `17.6dp` gap), row-end rubber-band pull, hover chevrons, Lunar Link cursor visibility on UDP `27184` |
| Settings Theater | `ui/settings/LunarSettingsScreen.kt`, `SettingsSubPages.kt` | Fullscreen blurred-veil two-column Lunar 3.3 Settings, 1D D-pad focus stack, 4-col Wallpaper grid, 6-col App Picker/Reorder grid |
| Theme & Assets | `ui/theme/LunarTheme.kt`, `LunarTypography.kt`, `res/font/geist_*.ttf`, `res/drawable-nodpi/wallpaper_0..4.jpg` | Bundled Geist typography & Lunar curated wallpapers; icon `ic_lunar_launcher.png`, banner `tv_banner.xml`/`tv_banner_art.png` |
