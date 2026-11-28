# Android APK

Chess Lab is a native Kotlin/Jetpack Compose Android app. The older Streamlit prototype remains in `app.py`.

## Build
GitHub Actions builds a debug APK on pushes to `main`. Open **Actions → Android APK** and download the `chess-lab-debug-apk` artifact from a successful run.

## Current scope
- Native dark-theme Android UI.
- Lichess token verification and recent-game import.
- Game list and move navigation.
- Stockfish Android ARM64 archive import (`.tar.gz`); only the engine executable is extracted.
- Local UCI analysis with MultiPV output (depth 14, 2 threads, 128 MB hash defaults).

## Stockfish setup
On the Engine tab, choose the Stockfish Android ARM64 `.tar.gz` archive. The importer validates the ELF header and AArch64 machine type, then extracts the engine into app-private storage. Use **Test & analyse current position** from the Analysis tab.

The supplied archive is not committed to this repository or embedded in the APK: it is a ~77 MB compressed distribution and includes source files. Import it on the phone instead.

## Device verification still required
Android 10+ may restrict execution of binaries extracted into writable app storage on some device/OS combinations. The archive is structurally Android ARM64/API 29 compatible, but successful process execution must be confirmed on the physical OnePlus Nord CE 4. If Android blocks execution, the engine will need to be packaged as a native library/JNI integration instead.

## Licensing
Stockfish is GPLv3. The supplied distribution contains the upstream license as `stockfish/Copying.txt`. If redistributing an APK containing Stockfish, include the corresponding source for the exact engine binary and comply with GPLv3. This app imports the user's archive rather than redistributing the binary.

## Security
The Lichess token is entered at runtime and sent to Lichess over HTTPS. Do not commit tokens.
