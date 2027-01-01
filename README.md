# Chess Lab

Open one of your Lichess games and see, at every move, what a human would probably play and who would probably win.

**Install:** https://github.com/deep4footprints-blip/Chess-lab/releases/latest/download/chess-lab.apk (Android 8+, arm64)

- **Win chances** for White, a draw and Black, from a network trained on human games.
- **The three most likely moves**, each with its chance, what the win chances become after it, and how people would carry on.
- **Your own lines:** tap a move or drag a piece, or let the likely moves play out.
- **Predict as** two grandmasters (the default) or the two players, by their Lichess ratings.
- **Summary** when a game opens: what happened, where it turned, accuracy, mistakes, thinking time.
- **Review guide:** fast-forwards to each critical moment of both sides. You play the move you think was right, then say what it does, then see the answer with the line that proves it.
- **Positions:** the quiet turning points of the game. You judge who is better, mark the weak points and the worst piece, choose the plan and the defence, then read the full explanation. Explore can explain any position the same way.
- **Move sounds**, made from scratch by `tools/sounds/make.py`.

No move chance or win chance comes from a chess engine. Stockfish has other jobs: it can be shown beside them (and switched off), it is the referee in the review, and it checks the plans when a position is explained.

## How a position is explained

The order follows how grandmasters describe their own thinking (Aagaard: weaknesses, worst piece, the opponent's idea; Steinitz: an advantage that fades must be used, one that lasts can be nursed).

- `insight/Anatomy.kt` reads facts off the board: weak pawns, holes, outposts and safe routes to them, king cover, space, files, pawn breaks.
- `insight/Structures.kt` knows 20+ pawn structures, with plans in attack and defence for both sides. `insight/Plans.kt` adds plans that come from the position itself.
- `insight/Reader.kt` tests every plan against what strong play does: three Stockfish lines, and the grandmaster network playing on from its three likeliest moves. Plans those lines follow come first, with the line as proof. A plan they never start is labelled so. Pawn breaks are checked for timing.
- The worst piece comes from what Stockfish says each piece is worth on its square, together with a reason that can be seen on the board.
- Advice on trades takes the pieces off for both sides and asks again. It is shown only when the network and Stockfish agree.

## How the review works

Stockfish looks at every position, then longer at the costliest ones (a move that gives away 7 or more points of winning chance on Lichess's published curve). Up to eight are kept, shared between both sides, including hard moves that a player found. Reasons come from `review/Why.kt`, which plays the engine's line out and states only what it can see there: mate, material won once captures settle, a threat and what it would win, a piece under attack, a square now covered. If nothing can be shown, the guide does not ask for a reason. Accuracy follows Lichess's published formula, but with shorter thinking, so it can differ from Lichess by a few points.

## How the numbers are made

One neural network looks once at the last eight positions and both ratings. It gives a chance for every legal move, and a chance for each result. There is no search.

| | Maia-3 79M, "These players" | DSC-79M, "Two grandmasters" |
|---|---|---|
| Learned from | Lichess games at all levels | Lichess 2200+ and tournament games, then classical games between 2400+ players |
| Named the move played, 2,500 Lichess games, average 1600 | 54.8% (top three 81.5%) | 50.6% (78.0%) |
| Result log loss on those games (always guessing the average: 0.842) | 0.614 | 0.691 |

`tools/models/evaluate.py` reproduces the table. Neither network knows the clock.

## Build

GitHub Actions builds everything: it exports the networks, compiles Stockfish, runs the tests against the real networks, and publishes the APK from `main`. See `NOTICE.md` for credits and licences.
