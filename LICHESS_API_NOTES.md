# Lichess API implementation notes

## Authentication
- `GET https://lichess.org/api/account` verifies the Bearer token.
- Use least-privilege read-only scopes for importing games.
- Send `Authorization: Bearer <token>`; never put tokens in URLs or source files.

## User game export
- `GET /api/games/user/{username}`
- Request `Accept: application/x-ndjson` for newline-delimited JSON.
- Useful parameters: `max`, `since`, `until`, `rated`, `perfType`, `color`, `moves`, `pgnInJson`, `tags`, `clocks`, `evals`, `accuracy`, `opening`, `division`, `finished`, `sort`.
- Stream responses; archives can be large.
- Lichess documents export throughput limits: 20 games/s anonymous, 30 games/s authenticated, 60 games/s when downloading your own games.
- On HTTP 429, wait at least 60 seconds before retrying.

## Other endpoints
- Single game: `GET /game/export/{gameId}`
- Cached eval: `GET /api/cloud-eval?fen=...` (cache lookup only, not on-demand analysis)
- Rating history: `GET /api/user/{username}/rating-history`

References: https://lichess.org/api and https://github.com/lichess-org/api
