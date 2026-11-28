# Android APK (native Kotlin)

The primary target is a native Android application. The older Streamlit prototype remains in `app.py` for reference; it is not the Android app.

## Build an APK

GitHub Actions builds a debug APK on every push to `main`. Open the repository's **Actions → Android APK** workflow and download the `chess-lab-debug-apk` artifact from a successful run.

For a local build, use JDK 17 and Android SDK platform 35:

```bash
gradle :app:assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`.

## Current Android functionality

- Native dark-theme Android UI (Jetpack Compose).
- Lichess token verification and recent game import.
- Game list and move-by-move board display.
- On-device LCZero UCI process runner scaffold, with import of an Android-compatible engine executable and network file still to be wired into the UI.

## LCZero on Android: important

A Windows/Linux/macOS `lc0` executable cannot run on Android. The engine must be built for Android and the phone's ABI (normally `arm64-v8a`). The network weights are a separate file and may be large; they should be imported/downloaded separately rather than bundled into the APK.

The repository currently does **not** bundle an Android LCZero binary or network weights. The first APK therefore provides the native app and Lichess/game-viewing foundation, not a fully operational local analysis engine yet. Do not treat engine configuration controls as proof that LCZero analysis is already working.

## Security

The Lichess token is entered at runtime and sent to Lichess over HTTPS. Do not commit tokens. Before a public release, add encrypted token persistence (Android Keystore) or keep it session-only, plus explicit token revocation guidance.
