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

**Lunar Launcher for Android** is a calm, fluid, native launcher built specifically for Android TV and NVIDIA Shield. Powered by Jetpack Compose, analytical damped-harmonic spring physics, and pre-blurred translucent glass surfaces compatible with Android 11+, it delivers locked **60 FPS** navigation while treating both D-pad and **LG Magic Remote** pointers as first-class inputs.

- **Translucent Glass &amp; Spring Physics** — Pre-blurred frosted backdrop plates, refractive glass rims, top-edge sliding dock shine, cursor-tracked 3D tilt and specular glare, and directional tile stretch.
- **Native Content Suggestions** — Native Android TV `TvProvider` integration featuring Continue Watching and Next Up from Jellyfin and Android TV channels, plus customizable blended suggestion rows (`Recent`, `Interleaved`, or `Grouped`) with optional provider badges.
- **Locked 60 FPS Performance** — Verified R8-minified release baseline on NVIDIA Shield at **0.00% jank** (9 ms P50, 11 ms P99, 3 ms GPU, 0 missed Vsyncs) with 0% idle CPU when springs settle.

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

### Option A — Directly from your LG TV *(Recommended for Lunar UI for webOS users)*

Open **[Lunar UI for webOS](https://github.com/spaceXrace/lunar-webos)** → **Settings → Lunar Launcher** to automatically install **Lunar Launcher**, **Lunar Keyboard**, and **Lunar Link** over your local network.

### Option B — Desktop Installer *(Recommended for everyone else)*

Download **Lunar Installer** from [GitHub Releases](https://github.com/spaceXrace/lunar-android/releases/latest) for:

- **Windows:** `.exe` / `.zip`
- **macOS (ARM64 &amp; Intel):** `.dmg` / `.zip`
- **Linux:** `.AppImage` / `.tar.gz`

It connects over Network ADB, fetches the latest **Lunar Launcher** release, optionally installs **Lunar Keyboard**, and sets Lunar Launcher as your default Home screen.

### Option C — Standalone APK (Sideload)

Sideload the standalone launcher APK (`lunar-launcher.apk` — launcher only, does not bundle Lunar Keyboard or Lunar Link) directly via **AFTVnews Downloader**, a USB drive, or Send Files to TV:

- **AFTVnews Downloader Code:** `7985478`
- **Direct URL:** `https://github.com/spaceXrace/lunar-android/releases/latest/download/lunar-launcher.apk`

The **Native Content Suggestions** permission (`TV Listings`) can be granted directly inside Lunar Launcher with a single tap (no ADB needed), and an optional Home-button override is available via Android Accessibility settings.

---

## Uninstalling

Lunar Launcher restores or enables a backup Home launcher (Projectivy or Android TV Home) **before** removing itself, so uninstalling never leaves a black Home screen:

- **Desktop Installer:** Connect to your Android box and click **Uninstall Lunar Launcher** and confirm. If the box is already stuck on a blank screen, click **Restore Home launcher** instead — it enables and selects an installed backup launcher.
- **From Lunar Launcher:** Open **Settings → System → Uninstall Lunar Launcher**. Lunar checks for another enabled Home launcher first and opens Android's uninstaller only when it's safe; otherwise it points you to Android Settings to enable a backup launcher.
- **Command line (Shield):** `./deploy_shield.sh uninstall` switches Home to a backup launcher first and then uninstalls Lunar Launcher. If only a blank screen remains, `./deploy_shield.sh restore-home` enables and selects the stock launcher over ADB.

Installing Lunar Launcher with the desktop installer also leaves a backup Home launcher enabled, so removing it later from Android Settings falls back to a real launcher automatically. Lunar Keyboard stays installed unless you uninstall it separately.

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
./deploy_shield.sh                 # deploy
./deploy_shield.sh uninstall       # restore Home first, then uninstall Lunar
./deploy_shield.sh restore-home    # fix a blank screen by enabling/selecting a backup launcher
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

Lunar Launcher's visual language, translucent glass shaders, and spring motion physics are inspired by the **Lumen** design lineage:

- [samrenfrew/lumen-webos](https://github.com/samrenfrew/lumen-webos) — Native Lumen visual, shader, and motion reference
- [ammar027/lumen-webos](https://github.com/ammar027/lumen-webos) — Original Lumen webOS fork
- [partridgeworks/webos-launcher](https://github.com/partridgeworks/webos-launcher) — Foundational webOS launcher lineage (MIT)
- [Geist](https://github.com/vercel/geist-font) — Bundled typeface (SIL OFL 1.1)
- [Jetpack Compose](https://developer.android.com/compose) &amp; [Coil](https://coil-kt.github.io/coil/) — UI toolkit and image loading

See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for full notices. Not affiliated with Google, NVIDIA, LG Electronics, or any third-party app vendor.

---

## License

Released under the [MIT License](LICENSE).
