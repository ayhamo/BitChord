# BitChord for Windows (this fork)

The desktop app is `desktopApp`, a Compose Multiplatform app that draws the phone's own player UI from `sharedUi`. Upstream removed its copy; this fork keeps it for Windows x64. The Gradle file still has macOS and Linux package targets, but this fork neither builds nor tests them.

## Install

1. Download `BitChord.Portable.zip` from the newest `fork-pc-v...` entry on the [releases page](https://github.com/ayhamo/BitChord/releases).
2. Unzip it anywhere and run `BitChord Portable\BitChord.exe`. Java is inside.

Settings, logins, caches and offline songs are kept in `BitChord Portable\data`, so the folder can be moved whole. `BitChord (log).bat` runs the same app and writes `data\bitchord.log`.

## Updates

The app looks through this fork's releases for the newest `fork-pc-v<version>`. It offers a higher version, or the same version with a higher `Build: N` line in the notes. It downloads the zip, checks it against `SHA256SUMS.txt`, and `BitChordUpdate.exe` swaps the files. `data` is left alone. You can also check by hand in Settings > About.

## Build

From Git Bash in the repository root, with Docker running:

```bash
MSYS_NO_PATHCONV=1 docker run --rm -v "$(pwd -W):/work" -v "$(pwd -W)/out:/out" -v bitchord-gradle:/root/.gradle eclipse-temurin:21-jdk bash /work/docker/pc-build.sh
```

The zip lands in `out/`. `docker/pc-test.sh` runs the unit tests in the same image, and `docker/pc-run.sh` starts a built copy with its own data. A local build has build number 0.

Without Docker, `:desktopApp` needs JDK 21; on an older JDK Gradle leaves the module out.

## Release

`.github/workflows/fork-pc-release.yml` runs on every push to `main` that touches more than docs. It runs the PC tests, builds the zip and publishes `fork-pc-v<version>`, replacing a release of the same version. The version is `bitchordVersionName` in `build.gradle.kts`. The release is never marked "Latest", because the phone's update check reads that one.
