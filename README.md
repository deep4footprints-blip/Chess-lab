# Chess Lab

A local-first chess analysis workbench inspired by LCZero Live.

## Scope
- Import games from Lichess with a read-only Personal Access Token.
- Verify the token through `GET /api/account`.
- Stream games through `GET /api/games/user/{username}` as NDJSON/PGN.
- Analyse positions using a locally installed LCZero engine.
- Explore MultiPV, WDL, evaluation, Contempt sensitivity, sharpness-by-move and situational move roles.

## Planned architecture
- Streamlit interface
- Lichess API client
- LCZero UCI engine integration
- Metrics and visualisation layer
- Unit tests and reference-position validation

## Important
This repository is currently a project scaffold; the executable app is not yet committed. LCZero requires a local or hosted runtime and cannot run on GitHub Pages.

Sharpness must be labelled as a proxy until its aggregation is validated against LCZero Live. Neural-network policy priors, search visit shares and played moves are distinct metrics.

Never commit your Lichess token, engine binary or network weights.
