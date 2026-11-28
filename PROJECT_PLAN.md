# Chess Lab roadmap

## P0 — personal analysis loop
- Secure local token entry and account verification.
- Stream Lichess games with filters and rate-limit handling.
- Parse PGN, clocks and game metadata.
- Run LCZero locally with configurable search budget and MultiPV.
- Store raw engine output and engine/network configuration.
- Show board, move list, best lines, WDL and evaluation timeline.
- Calculate move loss in a clearly labelled expected-score scale.
- Add unit tests and reference-position validation.

## P1 — LCZero-style positional analysis
- Contempt sweep, initially -150 to +200.
- Record evaluation/WDL and preferred move at each setting.
- Positional sharpness and per-move sharpness delta.
- Situational roles: best, equally good, solid, ambitious, speculative, defensive.
- Show policy prior separately from search visit share.

## P2 — player insights
- Aggregates by opening, colour, time control and game phase.
- Trends in sharpness creation/reduction, risk-taking and simplification.
- Opening repertoire and recurring patterns.
- Export annotated PGN and reports.

## Metric integrity
LCZero Live's public explanation does not fully specify its production sharpness aggregation/normalisation. Label approximations as proxies until validated. Policy prior, search visits and played moves are different quantities.
