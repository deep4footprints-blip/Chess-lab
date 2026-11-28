# Chess Lab

A personal Lichess game analysis workbench with local UCI engine analysis. LCZero is the intended engine for neural-network evaluation and Contempt experiments.

## Current MVP
- Verify a Lichess personal access token with `GET /api/account`.
- Import recent games using the Lichess NDJSON user-games endpoint.
- Browse imported games, inspect metadata and navigate move-by-move.
- Analyze the selected position with a locally installed UCI engine.
- Request MultiPV candidate lines and, when the engine exposes a UCI `Contempt` option, sweep configured Contempt values.
- Plot expected score against Contempt and show an explicitly labelled experimental sharpness-sensitivity proxy.

## Run locally

Requires Python 3.10+ and a local UCI engine. For LCZero, install an LCZero build, download a compatible network, and configure its backend/device according to the LCZero documentation.

```bash
python -m venv .venv
# Windows: .venv\\Scripts\\activate
# macOS/Linux: source .venv/bin/activate
pip install -r requirements.txt
streamlit run app.py
```

Enter your Lichess username and a **read-only** personal access token in the sidebar. Set the engine executable to `lc0` if it is on PATH, or provide its full path. Engine arguments are optional.

## Important limitations
- This is an initial working MVP, not a reproduction of the LCZero Live website.
- The displayed sharpness sensitivity is a transparent experimental proxy. The exact LCZero Live production formula/aggregation is not claimed or implemented.
- Contempt support is detected from the engine's advertised UCI options. If no option named `Contempt` exists, the app warns and does not claim that a sweep occurred.
- Position analysis currently runs on the selected position only. Batch game analysis, player-level aggregates, opening reports, export, persistent caching and background jobs are future work.
- A cloud deployment must provide an isolated runtime with LCZero binary and network weights; GitHub Pages alone cannot run the engine.

## Security
The token is held in Streamlit session state and sent only to Lichess over HTTPS. It is not persisted by the app or committed to this repository. Do not deploy this initial version publicly with shared server-side sessions; add per-user authentication and secret isolation first. Revoke any token that is exposed.

See [PROJECT_PLAN.md](PROJECT_PLAN.md), [LICHESS_API_NOTES.md](LICHESS_API_NOTES.md), and [ENGINE_SETUP.md](ENGINE_SETUP.md).
