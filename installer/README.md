# Lunar Installer

A tiny, self-contained native desktop app for **Windows, macOS, and Linux** that installs **Lunar Launcher** (`dev.lunar.launcher`) and optionally **Lunar Keyboard** (`dev.lunar.keyboard`) on an Android TV box (such as an NVIDIA Shield) over the home network.

Built in **Rust** with **`eframe` / `egui` on the `glow` (OpenGL) renderer**, with subsetted embedded Geist fonts and a runtime-generated Lunar Dark background. There is no Electron, Node, Java, Python, `adb`, or command line dependency:

- Linux binary: ~6.3 MB stripped (~3.0 MB `.tar.gz`)
- No node_modules, no browser runtime, no external CLI tools
- A pure-Rust ADB client speaks the real ADB packet protocol over TCP port 5555
- GitHub release lookup + APK download use pure-Rust `ureq`/rustls (no OpenSSL)

## Using it

Download the asset matching your computer from the GitHub release:

| OS | Asset | How |
|---|---|---|
| Windows | `Lunar-Installer-<ver>-windows-x64.exe` | Run the `.exe` directly (single file, statically linked CRT) |
| macOS | `Lunar-Installer-<ver>-macos-x64.dmg` / `-arm64.dmg` | Open the `.dmg` and drag `Lunar Installer.app` to Applications |
| Linux | `Lunar-Installer-<ver>-linux-x86_64.AppImage` or `.tar.gz` | Run the AppImage directly (`chmod +x`), or extract and run `./lunar-installer` |

On the Android box (with its remote):

1. **Developer options:** Settings → Device Preferences → About → select **Build** 7 times. (Google TV: Settings → System → About → Android TV OS build.)
2. **Network debugging:** Settings → Device Preferences → Developer options → turn on **USB debugging** and **Network debugging**. On NVIDIA Shield, Network debugging opens ADB on port 5555.
3. **IP address:** shown right in the Network debugging screen, or under Settings → Device Preferences → About → Status. Keep the Android box and computer on the same home network.

Then in the app, step through **Prepare → Connect → Install → Done**: the scan finds the Android box automatically (or type an IP / `host:port`), click **Connect**, and accept the box's **Allow debugging** prompt (tick *Always allow from this computer*). The app pulls the latest releases from GitHub:

- **Lunar Launcher** from `spaceXrace/lunar-android` releases (always installed)
- **Lunar Keyboard** from `spaceXrace/lunar-keyboard` releases (installed and enabled when the keyboard option is checked; skipped completely when unchecked)

Each APK is verified against its published SHA-256 when available, then:

- push to `/data/local/tmp/lunar-launcher.apk` (and `/data/local/tmp/lunar-keyboard.apk` when selected) via ADB sync
- `pm install -r -d -g` (`-d` allows installing an older build over a newer one without uninstalling and losing settings)
- grant `READ_TV_LISTINGS` to `dev.lunar.launcher` and `RECORD_AUDIO` to `dev.lunar.keyboard`
- optionally set Home (`set-home-activity --user 0`, role-holder fallback, verified via the resolved HOME activity; if the stock Android TV launcher still outranks Lunar, enables Lunar's Home-button accessibility override)
- enable and set Lunar Keyboard (`ime enable` / `ime set` `dev.lunar.keyboard/.LunarImeService`)
- ensure a backup Home launcher stays enabled before selecting Lunar as Home
- launch Lunar Launcher, clean up temp APKs, refresh version, report any finishing warnings

On the **Connect** step after connecting, you can also:

- **Uninstall Lunar Launcher** (with confirmation): enables and selects a backup Home launcher (Projectivy or Android TV Home) first, verifies Home switched, and only then removes Lunar Launcher. If no backup Home launcher is available it refuses to uninstall so the box keeps working.
- **Restore Home launcher** (when Lunar isn't installed): enables and selects an installed backup launcher over ADB to recover a box stuck on Android's blank `FallbackHome` screen.

If no release is published yet or GitHub is unreachable, the app clearly says so and accepts a local launcher `.apk` path (paste or type it in the text field, pass it as the first CLI argument, or set `LUNAR_APK_PATH`). A local Lunar Keyboard APK can be supplied with `LUNAR_KEYBOARD_APK_PATH`.

## UI

Same Lunar visual language as the rest of the project: Lunar Dark background with subtle cyan/violet glow, dark liquid-glass cards, Geist font, and generous outer/top margins. It is a traditional fixed-footer wizard with four steps (**Prepare → Connect → Install → Done**), **Back** / **Next →** navigation, a prominent live status card at the top, host chips, device and release cards, toggle switches, a stage checklist with live progress, result warnings, and a copyable technical log. Only the active step is shown; its card scrolls internally if the window is too short for the content. The header uses a clean, symmetric, high-resolution Lunar mark.

## Requirements and caveats

- The Android box needs ADB over network on port **5555** (`Network debugging` on Shield). Some Google TV / Android TV builds only expose USB debugging; this app does not implement Android 11+ pairing-code wireless debugging.
- Android 10 (API 29) or newer on the box. No root.
- First connection shows the box's standard **Allow debugging?** prompt; the app stores its generated RSA key in its user-data folder, so it only asks once.
- Windows and macOS builds are unsigned: SmartScreen may warn on Windows; on macOS, right-click → Open if Gatekeeper complains (the bundle is ad-hoc signed so Apple Silicon accepts it).
- Linux needs OpenGL (with X11 or Wayland). A standard desktop session already provides it; AppImage support also expects FUSE or `--appimage-extract-and-run`.

## Project layout

```
installer/
  Cargo.toml / Cargo.lock
  build.rs                    Windows icon/version resource embedding
  assets/
    lunar_mark.png            crisp symmetric transparent header mark
    icon.png / icon.ico       window/app icon
    geist_*.ttf, hack_mono.ttf  subsetted embedded fonts
  packaging/
    linux-package.sh          tar.gz + AppImage
    linux-appimage.sh         single-file AppImage bundle
    macos-bundle.sh           .app bundle + .dmg (icns, Info.plist, ad-hoc sign)
    dev.lunar.installer.desktop
  src/
    main.rs                   eframe boot, icon, Viewport/glow setup
    app.rs                    state, worker threads, events, config/key paths
    ui.rs                     all egui drawing (Lunar-style layout/widgets)
    lib.rs                    library exposed for tests
    constants.rs              package names, release repos, paths
    adb.rs                    pure-Rust TCP ADB: CNXN/AUTH/OPEN/WRTE/CLSE, shell, sync push
    key.rs                    RSA 2048 key gen/load (PKCS#8/PEM), Android pubkey blob, token signing
    network.rs                target parsing, interface/subnet scan, port probe
    release.rs                parameterized GitHub release lookup for launcher + keyboard, download, SHA-256, cache, local APK check
    install.rs                device info + install, safe Home restore and uninstall pipelines
    util.rs                   formatting, timestamps, platform label
  tests/
    adb_tcp.rs                fake ADB daemon: auth signature→pubkey, shell, refusal/cancel/reject
    install.rs                install pipeline, failures, warnings, options
    network.rs                target parsing, scan candidates, port probe
    live.rs                   opt-in test against a real TV (direct TCP ADB)
```

## Development

Requires Rust stable (1.95+; tested with 1.100). On Debian/Ubuntu build hosts install `libxkbcommon-dev libx11-dev libwayland-dev pkg-config`.

```bash
cd installer
cargo run --release          # build + run the app
cargo test                   # tests + opt-in live test (skipped by default)
cargo build --release        # target/release/lunar-installer
./packaging/linux-package.sh 0.2.2 target/release/lunar-installer
```

Useful environment variables:

- `LUNAR_USER_DATA_DIR=/tmp/foo` — override the data directory (key, cache, config).
- `LUNAR_DEVICE_ADDR=192.168.1.42` — always include this host/IP in the network scan (`SHIELD_ADDR` is also accepted as a fallback).
- `LUNAR_GITHUB_TOKEN=...` — optional GitHub token (Bearer auth) for higher API rate limits and private release downloads.
- `LUNAR_APK_PATH=/path/to/lunar-launcher.apk` — preselect a local launcher APK build (a CLI `.apk` argument also works).
- `LUNAR_KEYBOARD_APK_PATH=/path/to/lunar-keyboard.apk` — preselect a local keyboard APK instead of downloading it.

Data directory defaults:

- Linux: `~/.config/Lunar Installer/`
- macOS: `~/Library/Application Support/Lunar Installer/`
- Windows: `%APPDATA%\Lunar Installer\`

It stores `adbkey.pk8` (the generated 2048-bit RSA debugging key; an existing PEM key may be dropped there to reuse it), `config.json` (last TV address), and verified cache entries `cache/lunar-launcher-<tag>-<hash>.apk` and `cache/lunar-keyboard-<tag>-<hash>.apk`.

## Tests and verification

`cargo test` runs the unit and integration suites:

- **ADB protocol** (`tests/adb_tcp.rs`, `src/key.rs`): packet framing; AUTH token → RSA signature → public key flow against a fake daemon; shell stream OPEN/OKAY/WRTE/CLSE; direct-CNXN no-auth path; refused/cancelled/rejected errors; key generation, persistence, PEM loading, Android public-key blob layout, and RSA signature verification.
- **Install pipeline** (`tests/install.rs`): happy path with Lunar Launcher + Lunar Keyboard, missing keyboard rejection, push bytes/mode/paths, cleanup, signature-mismatch message, Home warning continuation, stock-launcher-priority Home override fallback, keyboard failure warning continuation, running-instance launch detection, skipped options, device prop/dumpsys parsing, backup-Home enablement, safe Home restore, and uninstall ordering/refusal without a fallback launcher.
- **Network** (`tests/network.rs`): IPv4/IPv6/host:port parsing, /24 scan candidate generation, small subnet handling, port probing against local sockets, explicit local scan.
- **Release** (`src/release.rs`): asset selection, digest parsing, distinct launcher/keyboard cache names, local HTTP download with progress, SHA-256 check, cache reuse/corruption, local APK validation.

Opt-in live test against a real Android box (e.g. Shield) using the exact desktop transport:

```bash
LUNAR_LIVE_ADB=1 LUNAR_DEVICE_ADDR=192.168.1.42 \
LUNAR_ADBKEY_PATH=/path/to/authorized-adbkey.pem \
LUNAR_APK_PATH=../app/build/outputs/apk/release/app-release.apk \
LUNAR_KEYBOARD_APK_PATH=/path/to/lunar-keyboard.apk \
cargo test --test live -- --nocapture
```

`LUNAR_ADBKEY_PATH` can be an existing authorized PEM/DER key so automation doesn't need to click the prompt. `LUNAR_KEYBOARD_APK_PATH` is optional; without it the live test installs Lunar Launcher standalone.

## Releases

`.github/workflows/release.yml` is the unified release workflow (rock + repo + desktop installer). It runs on pushed `v*` tags and manual dispatch:

- **Android APK (`android-apk`):** JDK 21, decodes optional signing keystore secret, runs `./gradlew :app:assembleRelease -PversionName="$VER"`, uploads the stable `lunar-launcher.apk` (permanent `/releases/latest/download/lunar-launcher.apk` URL).
- **Desktop installer matrix (`desktop-installer`):** runs `cargo test` then builds and packages on each OS:
  - **Linux (ubuntu-22.04):** `Lunar-Installer-${VER}-linux-x86_64.tar.gz`, `.AppImage`
  - **Windows:** `Lunar-Installer-${VER}-windows-x64.exe` (`+crt-static`)
  - **macOS:** `Lunar-Installer-${VER}-macos-{arm64,x64}.dmg`
- **Publish release (`publish-release`):** downloads all artifacts, generates `SHA256SUMS.txt`, and creates/updates the GitHub Release `v${VER}` with the standalone APK, all desktop installers, and checksums.

Release packaging uses the version from the pushed `v*` tag (`v<VER>`) or the `version` input on manual dispatch; keep `version` in `Cargo.toml` in sync. Code-signing/notarization secrets can be added later for signed Windows/macOS builds.
