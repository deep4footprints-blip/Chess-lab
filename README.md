# Chess Lab

Android app that imports your Lichess games, replays every position, analyses it with **Stockfish running locally on the phone**, and turns the engine output into move-quality labels, expected-score loss, position-sharpness proxies, critical moments and per-player trends.

Implements `chess_lab_product_and_metrics_spec.md` (P0 + P1 + the P2 dashboard).

## Install

Every push to `main` builds and publishes a signed APK:

**https://github.com/deep4footprints-blip/chess-lab/releases/latest/download/chess-lab.apk**

Requires an arm64 phone (practically all modern Android devices), Android 8.0+. The APK is ~70 MB because Stockfish's NNUE networks are embedded in the engine binary.

## First run

1. On lichess.org create a personal access token (Preferences → API access tokens). No scopes are needed for your own public games; add read scopes only if you want private ones.
2. Paste it into the app → *Verify and connect*. It is stored in Keystore-backed encrypted storage, sent only to lichess.org in an `Authorization` header, never put in URLs, logs or exports.
3. Run the engine self-test (start position + a mate-in-1), import games, analyse.

## What the numbers mean

All metrics are **Chess Lab's own proposed definitions** (`domain/Metrics.kt`, version `cl-metrics-1`), shown in *Settings → Metric definitions*. They are not Lichess accuracy and do not reproduce LCZero Live.

| Metric | Definition |
|---|---|
| Expected score | `ES = W + 0.5·D` from Stockfish's native WDL (`UCI_ShowWDL`); a labelled logistic fallback is used only if WDL is missing |
| Loss_ES | `max(0, ES_best − ES_played)`; played = top line of the resulting position, forced to 0 if the played move *is* the top line |
| Labels | Loss_ES ≤ 0.005 excellent, ≤ 0.015 good, ≤ 0.04 inaccuracy, ≤ 0.10 mistake, above blunder; *best* = engine top move |
| Move accuracy | `100·(1 − Loss_ES)^2` |
| CPL | centipawns, only for non-mate comparable positions |
| Sharpness proxy A | `100 × stdev(ES of the MultiPV candidates)` |
| ΔSharpness | after − before, only when both positions used the same budget/engine |

All engine scores are stored from **White's perspective**; conversion to the mover happens only inside the metrics code and is unit-tested. Raw engine lines (score, WDL, PV, depth, nodes, options, engine version, binary hash) are stored so metrics can be recomputed without re-running the engine.

Not claimed anywhere: LCZero policy priors, exact LCZero Live sharpness, intent from a single move.

## Architecture

```
domain/     pure Kotlin: perspective, ES/WDL, loss, accuracy, labels, spread, sharpness,
            phase, clocks, per-move analyzer, aggregates (unit-tested on the JVM)
engine/     UCI parser + MultiPV collector (pure), process wrapper, EngineManager
            (ELF/ABI checks, handshake, self-test, option negotiation)
chess/      legal replay, SAN generation, terminal detection (chesslib)
lichess/    NDJSON streaming client (429/5xx retry, resume, malformed-line tolerance)
data/       Room schema (Game, Position, AnalysisRun, CandidateLine, DerivedMetrics, MoveMetrics),
            token store, settings, repository
analysis/   AnalysisCoordinator (resumable, rechecks mistakes deeper) + foreground service
export/     annotated PGN, CSV, report, token redaction
ui/         Jetpack Compose: Games, Game analysis, Insights, Engine, Settings
```

Stockfish is compiled in CI from the official tag with the NDK (`tools/build-stockfish.sh`) and packaged as `libstockfish.so`. Android extracts it into the app's native-library directory, the one location from which executing a binary is allowed, and the app runs it as a UCI subprocess. Nothing is sent to a cloud engine.

## Build locally

```
tools/build-stockfish.sh      # needs the Android NDK + git + make; installs libstockfish.so into jniLibs
gradle :app:testDebugUnitTest :app:assembleRelease     # Gradle 8.14, JDK 17, Android SDK 35
```

## Licensing

Stockfish is GPLv3, so this app is distributed under GPLv3 too (see `LICENSE`). Engine source: https://github.com/official-stockfish/Stockfish. The APK is signed with a fixed key committed at `app/ci-signing.jks` so builds can be installed over each other; it is **not** a secret and must not be used for a store release.
