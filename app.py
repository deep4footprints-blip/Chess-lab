from __future__ import annotations

import io
import json
import os
import time
from dataclasses import dataclass
from typing import Any

import chess
import chess.pgn
import chess.svg
import chess.engine
import pandas as pd
import plotly.express as px
import requests
import streamlit as st
import streamlit.components.v1 as components

LICHESS = "https://lichess.org"
st.set_page_config(page_title="Chess Lab", page_icon="♟", layout="wide")

st.title("♟ Chess Lab")
st.caption("Your Lichess games, analyzed locally with a UCI chess engine. LCZero is supported; the app does not upload your games or engine settings to a third party.")

# ---- Lichess API ----
def lichess_get(path: str, token: str, params: dict[str, Any] | None = None, stream: bool = False):
    headers = {"Authorization": f"Bearer {token}", "Accept": "application/x-ndjson" if stream else "application/json"}
    response = requests.get(LICHESS + path, headers=headers, params=params, stream=stream, timeout=(15, 180))
    if response.status_code == 429:
        raise RuntimeError("Lichess rate limit reached. Wait at least 60 seconds before retrying.")
    response.raise_for_status()
    return response

def verify_token(token: str) -> dict:
    return lichess_get("/api/account", token).json()

def import_games(username: str, token: str, max_games: int, rated_only: bool) -> list[dict]:
    params = {
        "max": max_games, "moves": "true", "pgnInJson": "true",
        "clocks": "true", "evals": "true", "opening": "true", "accuracy": "true",
        "rated": "true" if rated_only else "false", "finished": "true"
    }
    response = lichess_get(f"/api/games/user/{username}", token, params=params, stream=True)
    games = []
    for line in response.iter_lines(decode_unicode=True):
        if not line:
            continue
        try:
            games.append(json.loads(line))
        except json.JSONDecodeError:
            continue
    return games

def game_to_pgn(game: dict) -> chess.pgn.Game | None:
    pgn_text = game.get("pgn")
    if pgn_text:
        return chess.pgn.read_game(io.StringIO(pgn_text))
    moves = game.get("moves")
    if moves:
        headers = game.get("players", {})
        board = chess.Board(game.get("initialFen", chess.STARTING_FEN))
        parsed = chess.pgn.Game()
        parsed.setup(board)
        node = parsed
        try:
            for san in moves.split():
                node = node.add_variation(board.parse_san(san))
            return parsed
        except ValueError:
            return None
    return None

def game_label(g: dict) -> str:
    players = g.get("players", {})
    w = players.get("white", {}).get("user", {}).get("name", "White")
    b = players.get("black", {}).get("user", {}).get("name", "Black")
    result = g.get("winner")
    score = "1-0" if result == "white" else "0-1" if result == "black" else "½-½"
    return f"{w} vs {b} · {score} · {g.get('id', '')}"

# ---- Engine analysis ----
def open_engine(engine_path: str, engine_args: str):
    args = [x for x in engine_args.split() if x]
    engine = chess.engine.SimpleEngine.popen_uci([engine_path] + args)
    return engine

def wdl_expected(wdl) -> float | None:
    if wdl is None:
        return None
    return (wdl.wins + 0.5 * wdl.draws) / 1000.0

def analyse_position(engine, board: chess.Board, depth: int, multipv: int, contempt_sweep: list[int]):
    rows = []
    options = engine.options
    contempt_name = next((name for name in options if name.lower() == "contempt"), None)
    for contempt in contempt_sweep:
        limit = chess.engine.Limit(depth=depth)
        try:
            if contempt_name:
                engine.configure({contempt_name: contempt})
            infos = engine.analyse(board, limit, multipv=multipv)
        except Exception as exc:
            raise RuntimeError(f"Engine analysis failed at contempt {contempt}: {exc}") from exc
        if isinstance(infos, dict):
            infos = [infos]
        for rank, info in enumerate(infos, start=1):
            score = info.get("score")
            pov = score.pov(chess.WHITE) if score else None
            native_wdl = info.get("wdl")
            if native_wdl is not None:
                wdl = native_wdl.pov(chess.WHITE)
                wdl_source = "Engine-reported WDL"
            else:
                wdl = pov.wdl(model="sf") if pov else None
                wdl_source = "Stockfish-model estimate from score" if pov else "Unavailable"
            rows.append({
                "Contempt": contempt if contempt_name else None,
                "Line": rank,
                "Move": board.variation_san(info.get("pv", [])[:1]) if info.get("pv") else "—",
                "PV": board.variation_san(info.get("pv", [])[:8]) if info.get("pv") else "",
                "Eval (white cp)": pov.score() if pov else None,
                "Mate": pov.mate() if pov else None,
                "W": wdl.wins if wdl else None,
                "D": wdl.draws if wdl else None,
                "L": wdl.losses if wdl else None,
                "Expected score": wdl_expected(wdl),
                "WDL source": wdl_source,
                "Depth": info.get("depth")
            })
    return rows, bool(contempt_name)

def sharpness_proxy(rows: list[dict]) -> float | None:
    """Experimental proxy: standard deviation of top-line expected score over contempt settings.
    This is NOT the proprietary LCZero Live positional-sharpness formula."""
    top = [r["Expected score"] for r in rows if r["Line"] == 1 and r["Expected score"] is not None]
    if len(top) < 2:
        return None
    return float(pd.Series(top).std(ddof=0))

def render_board(board: chess.Board, lastmove: chess.Move | None = None):
    svg = chess.svg.board(board, size=460, lastmove=lastmove, coordinates=True)
    components.html(f"<div style='display:flex;justify-content:center'>{svg}</div>", height=490, scrolling=False)

# ---- Sidebar ----
with st.sidebar:
    st.header("Connection")
    token = st.text_input("Lichess personal access token", type="password", help="Use a read-only token. It stays in this Streamlit session and is never written to disk.")
    username = st.text_input("Lichess username")
    max_games = st.slider("Games to import", 10, 500, 100, 10)
    rated_only = st.checkbox("Rated games only", value=False)
    connect = st.button("Verify token & import games", type="primary", use_container_width=True)

    st.divider()
    st.header("Local engine")
    engine_path = st.text_input("UCI engine executable", value=os.getenv("CHESS_ENGINE_PATH", "lc0"), help="Use the full path if lc0 is not on PATH.")
    engine_args = st.text_input("Engine arguments", value=os.getenv("CHESS_ENGINE_ARGS", ""), help="Optional arguments, e.g. backend/device settings supported by your LCZero build.")
    depth = st.slider("Search depth", 5, 30, 12)
    multipv = st.slider("Candidate lines (MultiPV)", 1, 5, 3)
    contempt_values = st.text_input("Contempt sweep (comma-separated)", "-100,-50,0,50,100")

if connect:
    if not token.strip() or not username.strip():
        st.error("Enter both a Lichess token and username.")
    else:
        try:
            with st.spinner("Verifying token and importing games…"):
                account = verify_token(token.strip())
                if account.get("username", "").lower() != username.strip().lower():
                    st.warning(f"Token belongs to {account.get('username')}; importing the username you entered.")
                games = import_games(username.strip(), token.strip(), max_games, rated_only)
                st.session_state["games"] = games
                st.session_state["account"] = account
                st.session_state["username"] = username.strip()
            st.success(f"Imported {len(games)} games for {username}.")
        except requests.HTTPError as exc:
            st.error(f"Lichess API error: {exc}. Check username, token permissions and API availability.")
        except Exception as exc:
            st.error(str(exc))

games = st.session_state.get("games", [])
if not games:
    st.info("Connect your Lichess account from the sidebar to import your recent games.")
    st.markdown("""
    **MVP workflow**
    1. Create a read-only personal access token on Lichess.
    2. Enter your username and token in the sidebar.
    3. Import games, select one, and step through its moves.
    4. Configure a local UCI engine (LCZero recommended) and run position analysis.
    
    The first version imports games and supports local engine analysis. It does not yet reproduce LCZero Live's exact proprietary sharpness score.
    """)
    st.stop()

st.subheader(f"Imported games · {st.session_state.get('username', '')}")
game_rows = []
for g in games:
    game_rows.append({
        "Game": game_label(g),
        "Date": pd.to_datetime(g.get("createdAt"), unit="ms", errors="coerce"),
        "Speed": g.get("speed", ""),
        "Rated": g.get("rated", False),
        "Opening": (g.get("opening") or {}).get("name", ""),
        "Turns": len((g.get("moves") or "").split()) // 2
    })
df = pd.DataFrame(game_rows)
st.dataframe(df, use_container_width=True, hide_index=True)

labels = [game_label(g) for g in games]
selected_label = st.selectbox("Select a game", labels)
selected_game = games[labels.index(selected_label)]
pgn_game = game_to_pgn(selected_game)
if pgn_game is None:
    st.error("Could not parse this game's PGN/moves.")
    st.stop()

board = pgn_game.board()
nodes = [pgn_game]
for node in pgn_game.mainline():
    nodes.append(node)
max_ply = len(nodes) - 1
ply = st.slider("Move", 0, max_ply, 0, help="0 is the initial position.")
node = nodes[ply]
board = node.board()
last_move = node.move if ply else None

left, right = st.columns([1, 1])
with left:
    render_board(board, last_move)
    st.caption(f"Position after ply {ply} · {'White' if board.turn else 'Black'} to move")
with right:
    st.markdown("**Game details**")
    st.write({
        "Game ID": selected_game.get("id"),
        "Status": selected_game.get("status"),
        "Rated": selected_game.get("rated"),
        "Speed": selected_game.get("speed"),
        "Opening": (selected_game.get("opening") or {}).get("name"),
        "Winner": selected_game.get("winner") or "Draw/unknown"
    })
    st.markdown("**Move list**")
    st.code(pgn_game.accept(chess.pgn.StringExporter(headers=False, variations=False, comments=False)), language="text")

st.divider()
st.subheader("Engine analysis")
st.caption("Analysis runs on the machine hosting this app. LCZero requires a compatible binary and neural-network weights. Engine score conventions differ; raw engine output is retained.")

if st.button("Analyze current position", type="primary"):
    if not engine_path.strip():
        st.error("Provide a UCI engine executable.")
    else:
        try:
            sweep = [int(x.strip()) for x in contempt_values.split(",") if x.strip()]
            if not sweep:
                sweep = [0]
            with st.spinner("Starting engine and analyzing…"):
                engine = open_engine(engine_path.strip(), engine_args.strip())
                try:
                    rows, contempt_supported = analyse_position(engine, board, depth, multipv, sweep)
                finally:
                    engine.quit()
            st.session_state["analysis_rows"] = rows
            st.session_state["contempt_supported"] = contempt_supported
            st.session_state["analysis_fen"] = board.fen()
        except FileNotFoundError:
            st.error("Engine executable not found. Install LCZero or another UCI engine and enter its full path.")
        except Exception as exc:
            st.error(str(exc))

rows = st.session_state.get("analysis_rows")
if rows and st.session_state.get("analysis_fen") == board.fen():
    result = pd.DataFrame(rows)
    if not st.session_state.get("contempt_supported"):
        st.warning("This engine does not expose a UCI option named Contempt. The sweep could not vary contempt; the score below is not a contempt-sensitivity measurement.")
    else:
        st.caption("Contempt sensitivity is shown as an experimental proxy, not the LCZero Live production metric.")
    top = result[result["Line"] == 1].dropna(subset=["Expected score"])
    metric = sharpness_proxy(rows) if st.session_state.get("contempt_supported") else None
    m1, m2, m3 = st.columns(3)
    m1.metric("Top line eval (White cp)", str(result.iloc[0]["Eval (white cp)"]))
    m2.metric("Top line expected score", f"{result.iloc[0]['Expected score']:.3f}" if pd.notna(result.iloc[0]["Expected score"]) else "—")
    m3.metric("Sharpness sensitivity proxy", f"{metric:.4f}" if metric is not None else "N/A")
    st.dataframe(result, use_container_width=True, hide_index=True)
    if not top.empty:
        fig = px.line(top, x="Contempt", y="Expected score", markers=True, title="Expected score across Contempt settings")
        st.plotly_chart(fig, use_container_width=True)

st.caption("Security: do not paste a token into screenshots or share it. Revoke it in Lichess settings if exposed. For a public deployment, add proper per-user secret isolation before enabling authentication.")
