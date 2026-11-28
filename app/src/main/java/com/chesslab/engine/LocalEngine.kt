package com.chesslab.engine

import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Square

object LocalEngine {
    private val glyphs = mapOf(
        "WHITE_KING" to "♔", "WHITE_QUEEN" to "♕", "WHITE_ROOK" to "♖",
        "WHITE_BISHOP" to "♗", "WHITE_KNIGHT" to "♘", "WHITE_PAWN" to "♙",
        "BLACK_KING" to "♚", "BLACK_QUEEN" to "♛", "BLACK_ROOK" to "♜",
        "BLACK_BISHOP" to "♝", "BLACK_KNIGHT" to "♞", "BLACK_PAWN" to "♟"
    )

    fun replay(moves: List<String>): Board {
        val board = Board()
        moves.forEach { sanOrUci ->
            val legal = board.legalMoves().firstOrNull { it.toString() == sanOrUci }
            if (legal != null) board.doMove(legal) else {
                val parsed = board.legalMoves().firstOrNull { candidate ->
                    runCatching { board.doMove(candidate); val ok = board.undoMove(); ok && candidate.toString() == sanOrUci }.getOrDefault(false)
                }
                if (parsed != null) board.doMove(parsed) else error("Could not replay move: $sanOrUci")
            }
        }
        return board
    }

    fun positionFen(moves: List<String>): String = replay(moves).fen

    fun boardGlyphs(moves: List<String>): List<String> {
        val board = replay(moves)
        return (8 downTo 1).flatMap { rank ->
            ('a'..'h').map { file ->
                val square = Square.valueOf("$file$rank".uppercase())
                val piece = board.getPiece(square).toString()
                glyphs[piece] ?: ""
            }
        }
    }
}
