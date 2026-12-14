# Contributing

The canonical repository is on GitLab: https://gitlab.com/aa22396584/wear-pointer. Issues and merge requests go there. The GitHub repository is a read-only mirror with issues turned off.

Coding agents: read [AGENTS.md](AGENTS.md) first.

## Before you open a merge request

Run the checks for the part you changed. CI runs the tests and builds again on Linux; it has no watch, no phone and no desktop session, so it says nothing about behaviour on hardware.

### Desktop receiver (`receiver/`)

Rust 1.89 or newer. On Linux, install `pkg-config` and `libdbus-1-dev` first.

```bash
cd receiver
cargo fmt --all -- --check
cargo clippy --workspace --all-targets -- -D warnings
cargo test --workspace
cargo build -p wear-pointer --release --bins
```

A change behind the optional Linux backend also needs `cargo build -p wear-pointer --release --features uinput --bins`.

### Watch and phone apps (`wearos/`)

JDK 17 or newer and the Android SDK packages `platforms;android-35`, `platforms;android-36` and `build-tools;35.0.0`. `wearos/` has no `local.properties`, so export `ANDROID_HOME`.

```bash
cd wearos
export ANDROID_HOME="$HOME/android-sdk"
./gradlew :shared:testDebugUnitTest :app:testDebugUnitTest :phone:testDebugUnitTest \
  :app:assembleDebug :phone:assembleDebug :probe:assembleDebug
```

Code in `wearos/shared` ships in both apps: test both after changing it. Every watch screen has to fit a 192dp round display at the largest font size; the table "What the Wear OS review checks" in [docs/play-release.md](docs/play-release.md) lists what Google's review rejected before. Swipe-to-dismiss on the watch's main screen is off on purpose (touchpad mode).

### Protocol

A change to the packet layout or the UUIDs changes [protocol/SPEC.md](protocol/SPEC.md), `protocol/v1.json`, the Kotlin encoder in `wearos/shared` and the Rust decoder in `receiver/crates/core` together, with the test vector updated on both sides.

### Harnesses

The emulator and desktop harnesses ([docs/emulator-harness.md](docs/emulator-harness.md), [docs/desktop-harness.md](docs/desktop-harness.md)) check the links without hardware. The first runs Android emulators (written for a Mac), the second needs an x86_64 Linux host with `/dev/kvm`; neither is part of CI.

## Say what was checked, and how

The README's [Current status](README.md#current-status) table keeps these apart, and a merge request should too:

- **unit tests**: `cargo test`, Gradle JVM tests;
- **emulators**: Wear OS and Android emulators over virtual Bluetooth;
- **hardware**: a physical watch, phone or computer. Name the device and the OS version, and add the log to `docs/evidence/` when it backs a number in the docs.

Something that was not run is written as not run. A number in the docs comes with the log or the command that produced it.

## Style

- Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/) as the history does: `feat(phone): …`, `fix(receiver): …`, `docs: …`, `test(harness): …`, `ci: …`.
- A user-visible change gets a line under **Unreleased** in [CHANGELOG.md](CHANGELOG.md).
- Rust is formatted with `cargo fmt`. Kotlin follows the surrounding code; no formatter is configured.
- Site-specific values, signing keys and service-account files never go into the repository (`wearos/key.properties` and `AGENTS.local.md` are gitignored).

## License

Contributions are under the [MIT License](LICENSE). Code ported from another project keeps that project's notice in [NOTICE](NOTICE).
