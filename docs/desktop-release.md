# Desktop release (GitLab Releases)

How the desktop receiver gets to [GitLab Releases](https://gitlab.com/aa22396584/wear-pointer/-/releases). Each archive is built on its own operating system. The version lives in `receiver/Cargo.toml` (`[workspace.package] version`); `receiver/crates/wear-pointer/Info.plist` and the default in `tools/package-macos-app.sh` follow it. The watch and phone apps have their own versions (`wearos/*/build.gradle.kts`, see [play-release.md](play-release.md)).

| File | Built on | Contents |
| --- | --- | --- |
| `WearPointer-vX-aarch64-macos.dmg` | an Apple Silicon Mac | `WearPointer.app` and an `Applications` link (`tools/package-macos-dmg.sh`) |
| `wear-pointer-vX-aarch64-macos.tar.gz` | the same Mac | `WearPointer.app` and the terminal wrapper `wear-pointer` (`tools/release/macos-cli-wrapper.sh`) |
| `wear-pointer-vX-x86_64-windows.zip` | Windows 11 x64 with the MSVC build tools and rustup | `WearPointer.exe` (the tray app: `wear-pointer-app.exe` renamed), `wear-pointer.exe` (the CLI), `Quick Start.txt` (`tools/release/windows-quick-start.txt` with the version filled in) |
| `wear-pointer-vX-x86_64-linux.tar.gz` | Docker `rust:1-bookworm` on x86_64 (the v0.4.0 binaries need glibc 2.35 or newer: Debian 12, Ubuntu 22.04 and later) | `wear-pointer`, `wear-pointer-app`, `install-linux.sh`, `icon-64.png` |
| `wear-pointer-vX-wearos.apk` | `:app:assembleRelease` | the signed Wear OS APK, for people who do not use Google Play |
| `SHA256SUMS.txt` | | `shasum -a 256` of the files above |

## Build

macOS, from the repository root:

```sh
(cd receiver && cargo build --release -p wear-pointer)
tools/package-macos-app.sh receiver/target/release/wear-pointer out X.Y.Z
tools/package-macos-dmg.sh out/WearPointer.app out/WearPointer-vX.Y.Z-aarch64-macos.dmg
tar -C out -czf out/wear-pointer-vX.Y.Z-aarch64-macos.tar.gz WearPointer.app wear-pointer
```

`package-macos-app.sh` also puts the terminal wrapper `out/wear-pointer` (from `tools/release/macos-cli-wrapper.sh`) beside the app, and sets `CFBundleVersion` from the version (0.4.1 gives 401) so each release has a higher build number.

Linux, on any x86_64 machine with Docker (the CI runner image):

```sh
docker run --rm -v "$PWD:/src" -w /src/receiver rust:1-bookworm sh -c \
  'apt-get update && apt-get install -y --no-install-recommends pkg-config libdbus-1-dev && cargo build --release -p wear-pointer'
```

Then pack `receiver/target/release/wear-pointer`, `receiver/target/release/wear-pointer-app`, `tools/install-linux.sh` and `receiver/crates/wear-pointer/assets/icon-64.png` flat into the `.tar.gz`.

The Linux archive is built without the `uinput` feature, as every release so far: it drives Hyprland (Omarchy), and `--backend uinput` says the backend is not in that build. Other desktops build from source with `--features uinput` (see the README).

Windows, in PowerShell with the MSVC build tools and a Rust toolchain on `PATH` (if rustup's home is not the default, set `RUSTUP_HOME` and `CARGO_HOME` and put the toolchain's `bin` folder on `PATH`):

```powershell
cd receiver; cargo build --release -p wear-pointer
```

Then zip `target\release\wear-pointer-app.exe` as `WearPointer.exe`, `target\release\wear-pointer.exe`, and `Quick Start.txt`.

## Publish

Upload each file, then create the release on the version tag with one asset link per file whose `direct_asset_path` is `/<file name>`. That makes `https://gitlab.com/aa22396584/wear-pointer/-/releases/vX.Y.Z/downloads/<file name>` work; the README links use that form. Put the SHA-256 list in the release notes as well.
