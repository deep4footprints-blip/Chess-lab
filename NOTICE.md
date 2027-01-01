# Credits and licences

Chess Lab is distributed as a whole under the GNU Affero General Public License v3 (the app's own code is also available under GPL v3, see `LICENSE`).

| Part | What it does here | Licence |
|---|---|---|
| [Maia-3 79M](https://huggingface.co/UofTCSSLab/Maia3-79M) by CSSLab, University of Toronto | Move and win chances for "These players" | AGPL-3.0 |
| [DSC-79M](https://huggingface.co/ChessDS/DSC-79M) by Albert W. Hamood / [ChessDS](https://chessds.com/) | Move and win chances for "Two grandmasters" | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) |
| [Stockfish](https://github.com/official-stockfish/Stockfish) | Second opinion, shown separately | GPL-3.0 |
| [ONNX Runtime](https://github.com/microsoft/onnxruntime) | Runs the networks | MIT |
| cburnett pieces by Colin M.L. Burnett | Board | GPL-2.0-or-later |
| Inter, Instrument Serif | Type | SIL OFL 1.1 |

Changes to the networks: converted to ONNX and stored with 8-bit weights that are expanded again when loaded. `tools/models/export.py` does this and compares the result with the original.

Both networks use the Chessformer design: Monroe, Eilender, Chalmers, Tang and Anderson, *Chessformer: A Unified Architecture for Chess Modeling*, ICLR 2026 ([arXiv 2605.19091](https://arxiv.org/abs/2605.19091)).
The idea of showing a player's likely next move with its chance comes from Vidit Gujrathi's Kibitz and the FIDE Predictor. Chess Lab is not connected to either.
