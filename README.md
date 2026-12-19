<p align="center">
  <img src="docs/assets/banner.jpg" alt="Lunar Launcher for Android" width="100%">
</p>

<h1 align="center">Lunar Launcher for Android</h1>

<p align="center">
  <strong>Beautiful, Calm &amp; Fluid Launcher for Android TV &amp; NVIDIA Shield</strong>
</p>

<p align="center">
  <a href="https://github.com/spaceXrace/lunar-android/releases/latest"><img src="https://img.shields.io/github/v/release/spaceXrace/lunar-android?style=flat-square&color=8ea4ff&label=release" alt="Latest Release"></a>
  <img src="https://img.shields.io/badge/platform-Android%20TV%20%2F%20Shield%20(API%2030%2B)-1f2430?style=flat-square" alt="Platform: Android TV">
  <img src="https://img.shields.io/badge/built%20with-Kotlin%20%2B%20Compose-1f2430?style=flat-square" alt="Built with Kotlin and Compose">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-34d399?style=flat-square" alt="MIT License"></a>
</p>

---

**Lunar Launcher for Android** brings the calm, liquid-glass feel of Lunar UI for webOS to Android TV and NVIDIA Shield. Built with Jetpack Compose, analytical damped-harmonic spring physics, and pre-blurred glass surfaces compatible with Android 11+, it delivers locked **60 FPS** navigation on NVIDIA Shield hardware while treating both D-pad and mouse/Magic Remote pointers as first-class inputs.

- **Liquid Glass &amp; Spring Physics** — Pre-blurred backdrop plates, chromatic rims, top-edge sliding dock shine, cursor-tracked 3D tilt and specular glare, directional tile stretch, and liquid bead handover for top-right actions.
- **Jellyfin Now Watching &amp; Mixed Rows** — Native Android TV `TvProvider` integration supporting Continue Watching / Next Up (including localized channels like German `Als Nächstes`) plus customizable **Mixed Suggestions rows** (`Recent`, `Interleaved`, or `Grouped`) with optional provider badges.
- **Fully Customizable Home** — Unlimited custom app rows, optional Liquid Glass docks, per-provider Android TV channel rows, custom aspect ratios, card sizes, max items, progress bars, wallpapers, and clock/label toggles.
- **Fullscreen Settings Theater** — Two-column blurred-veil master/detail settings screen with 4-column wallpaper picker, 6-column app picker &amp; reorder grid, and strict 1D D-pad focus memory alongside smooth mouse-wheel scrolling.
- **Locked 60 FPS on NVIDIA Shield** — Verified R8-minified release baseline at **0.00% jank** (9 ms P50, 11 ms P99, 3 ms GPU, 0 missed Vsyncs) with 0% idle CPU when springs settle.
- **Pointer-First &amp; D-pad Ready** — Instant hover-to-focus, scroll-jitter guard, drag-cancel protection, hover `<` / `>` row chevrons, and seamless compatibility with **Lunar Link** and the LG Magic Remote.

---

## The Lunar Ecosystem

<p align="center">
  <img src="docs/assets/lunar-ecosystem.jpg" alt="The Lunar Ecosystem" width="100%">
</p>

| Repository | Description |
|---|---|
| [Lunar UI for webOS](https://github.com/spaceXrace/lunar-webos) | Beautiful, Calm &amp; Fluid Interface for webOS. |
| **[Lunar Launcher for Android](https://github.com/spaceXrace/lunar-android)** | **Beautiful, Calm &amp; Fluid Launcher for Android.** *(← you are here)* |
| [Lunar Keyboard for Android](https://github.com/spaceXrace/lunar-keyboard) | Pointer-friendly, TV-optimized keyboard for Android. |
| [Lunar Link](https://github.com/spaceXrace/lunar-link) | Pointer Passthrough from webOS to Android. |

---

## Installation

### Option A: Desktop Installer *(Recommended)*

Download **Lunar Installer** for your computer from [GitHub Releases](https://github.com/spaceXrace/lunar-android/releases/latest):

- **Windows:** `.exe` / `.zip`
- **macOS (Apple Silicon &amp; Intel):** `.dmg` / `.zip`
- **Linux:** `.AppImage` / `.deb` / `.tar.gz`

Open the app and follow the guided steps. It's a tiny native Rust (`eframe`/`egui`) binary — no external `adb`, Java, Python, or command line required. It connects to your Android TV / NVIDIA Shield over Network ADB, automatically downloads the latest **Lunar Launcher** release (and optionally **Lunar Keyboard** from [`spaceXrace/lunar-keyboard`](https://github.com/spaceXrace/lunar-keyboard)), grants `READ_TV_LISTINGS`, and sets Lunar Launcher as your default Home launcher.

### Option B: Directly from LG webOS

If you use **[Lunar UI for webOS](https://github.com/spaceXrace/lunar-webos)** on a rooted LG TV, open **Settings → Lunar Launcher** on the TV. It installs **Lunar Launcher**, **Lunar Keyboard**, and **Lunar Link** onto your Android TV / NVIDIA Shield automatically over Wi-Fi ADB.

### Option C: Standalone APK

Download `lunar-launcher-<version>.apk` from [GitHub Releases](https://github.com/spaceXrace/lunar-android/releases/latest) and sideload it. Note that the standalone APK contains **only the launcher** (it does not bundle Lunar Keyboard or Lunar Link).

- **With ADB (recommended):** Set Lunar Launcher as the system default Home activity and grant TV channel access:
  ```bash
  adb install -r lunar-launcher-<version>.apk
  adb shell pm grant dev.lunar.launcher android.permission.READ_TV_LISTINGS
  adb shell cmd package set-home-activity dev.lunar.launcher/.MainActivity
  ```
- **Without ADB:** Enable the optional APK-only Home-button Accessibility fallback inside **Settings → System &amp; Launcher → Home Button Override (Accessibility)** so pressing Home returns to Lunar Launcher while keeping the stock launcher intact.

---

## Building from Source

### Android App (requires JDK 21 &amp; Android SDK)

```bash
export JAVA_HOME="$HOME/.local/jdks/jdk-21"
export ANDROID_HOME="$HOME/Android/Sdk"

./gradlew :app:assembleRelease
```

Or build, install, grant `READ_TV_LISTINGS`, and launch on a networked Shield in one command:

```bash
./deploy_shield.sh
```

Always test and ship the R8-minified release APK (`app/build/outputs/apk/release/app-release.apk`) to preserve locked 60 FPS performance.

### Desktop Installer (Rust)

```bash
cd installer
cargo run --release     # run the GUI installer
cargo build --release   # target/release/lunar-installer
cargo test              # run unit and integration tests
```

---

## Credits &amp; Attribution

Lunar Launcher's visual language, liquid glass shaders, and spring motion physics are inspired by the **Lumen** design lineage:

- [samrenfrew/lumen-webos](https://github.com/samrenfrew/lumen-webos) — Native Lumen visual, shader, and motion reference
- [ammar027/lumen-webos](https://github.com/ammar027/lumen-webos) — Original Lumen webOS fork
- [partridgeworks/webos-launcher](https://github.com/partridgeworks/webos-launcher) — Foundational webOS launcher lineage (MIT)
- [Geist](https://github.com/vercel/geist-font) — Bundled typeface (SIL OFL 1.1)
- [Jetpack Compose](https://developer.android.com/compose) &amp; [Coil](https://coil-kt.github.io/coil/) — UI toolkit and image loading

See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for full notices. Not affiliated with Google, NVIDIA, LG Electronics, or Apple Inc.

---

## License

Released under the [MIT License](LICENSE).
