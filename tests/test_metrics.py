import io
import chess
import chess.pgn

def test_pgn_mainline_parses():
    pgn = """[Event "Unit test"]
[Result "1-0"]

1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 1-0
"""
    game = chess.pgn.read_game(io.StringIO(pgn))
    assert game is not None
    moves = list(game.mainline_moves())
    assert len(moves) == 6
    board = game.end().board()
    assert board.fullmove_number == 4

def test_initial_position_fen():
    board = chess.Board()
    assert board.is_valid()
    assert board.turn == chess.WHITE
