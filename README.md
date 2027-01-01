# Chess Lab

Open one of your Lichess games and see, at every move, what a human would probably play and who would probably win.

**Install:** https://github.com/deep4footprints-blip/Chess-lab/releases/latest/download/chess-lab.apk (Android 8+, arm64)

- **Win chances** for White, a draw and Black, from a network trained on human games.
- **The three most likely moves**, each with its chance, what the win chances become after it, and how people would carry on.
- **Your own lines:** tap a move or drag a piece, or let the likely moves play out.
- **Predict as** the two players (by their Lichess ratings) or two grandmasters.

Nothing in those numbers comes from a chess engine. Stockfish can be shown beside them and switched off.

## How the numbers are made

One neural network looks once at the last eight positions and both ratings. It gives a chance for every legal move, and a chance for each result. There is no search.

| | Maia-3 79M, "These players" | DSC-79M, "Two grandmasters" |
|---|---|---|
| Learned from | Lichess games at all levels | Lichess 2200+ and tournament games, then classical games between 2400+ players |
| Named the move played, 2,500 Lichess games, average 1600 | 54.8% (top three 81.4%) | 50.9% (78.2%) |
| Result log loss on those games (always guessing the average: 0.842) | 0.614 | 0.689 |

`tools/models/evaluate.py` reproduces the table. Neither network knows the clock.

## Build

GitHub Actions builds everything: it exports the networks, compiles Stockfish, runs the tests against the real networks, and publishes the APK from `main`. See `NOTICE.md` for credits and licences.
