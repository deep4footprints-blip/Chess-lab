package app.chesslab.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChessSupportTest {
    private fun san(fen: String, vararg moves: String) = ChessSupport.replay(fen, moves.toList())

    @Test fun replaysScholarsMateAndDetectsCheckmate() {
        val r = san(ChessSupport.START_FEN, "e4", "e5", "Bc4", "Nc6", "Qh5", "Nf6", "Qxf7#")
        assertNull(r.error)
        assertEquals(listOf("e4", "e5", "Bc4", "Nc6", "Qh5", "Nf6", "Qxf7#"), r.plies.map { it.san })
        assertEquals(listOf("e2e4", "e7e5", "f1c4", "b8c6", "d1h5", "g8f6", "h5f7"), r.plies.map { it.uci })
        val last = r.plies.last().fenAfter
        assertEquals("r1bqkb1r/pppp1Qpp/2n2n2/4p3/2B1P3/8/PPPP1PPP/RNB1K1NR", last.substringBefore(' '))
        assertEquals("b", last.split(' ')[1])
        assertEquals(Terminal.CHECKMATE, ChessSupport.terminal(last))
    }

    @Test fun addsCheckSuffixAndIgnoresAnnotationsInInput() {
        val r = san(ChessSupport.START_FEN, "e4", "f5", "Qh5+")
        assertNull(r.error)
        assertEquals("Qh5+", r.plies[2].san)
        val r2 = san(ChessSupport.START_FEN, "e4!", "e5?!", "Nf3")
        assertNull(r2.error)
        assertEquals(listOf("e4", "e5", "Nf3"), r2.plies.map { it.san })
    }

    @Test fun castlingBothSidesAndZeroNotation() {
        val fen = "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1"
        val r = san(fen, "O-O", "O-O-O")
        assertNull(r.error)
        assertEquals(listOf("e1g1", "e8c8"), r.plies.map { it.uci })
        val z = san(fen, "0-0-0")
        assertEquals("e1c1", z.plies.single().uci)
    }

    @Test fun disambiguatesByFile() {
        val fen = "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1"
        val a = san(fen, "Rad1")
        assertNull(a.error)
        assertEquals("a1d1", a.plies[0].uci)
        assertEquals("Rad1", a.plies[0].san)
        val h = san(fen, "Rhd1")
        assertEquals("h1d1", h.plies[0].uci)
    }

    @Test fun promotionAndEnPassant() {
        val promo = san("8/P6k/8/8/8/8/8/K7 w - - 0 1", "a8=Q")
        assertNull(promo.error)
        assertEquals("a7a8q", promo.plies[0].uci)
        val under = san("8/P6k/8/8/8/8/8/K7 w - - 0 1", "a8=N")
        assertEquals("a7a8n", under.plies[0].uci)
        val ep = san("rnbqkbnr/ppp1pppp/8/8/3pP3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 3", "dxe3")
        assertNull(ep.error)
        assertEquals("d4e3", ep.plies[0].uci)
        assertEquals("dxe3", ep.plies[0].san)
    }

    @Test fun illegalMoveReportsPlyInsteadOfTruncatingSilently() {
        val r = san(ChessSupport.START_FEN, "e4", "e4")
        assertNotNull(r.error)
        assertTrue(r.error!!.contains("ply 2"))
        assertEquals(1, r.plies.size)
    }

    @Test fun stalemateIsTerminalButNotCheckmate() {
        assertEquals(Terminal.STALEMATE, ChessSupport.terminal("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1"))
        assertEquals(Terminal.NONE, ChessSupport.terminal(ChessSupport.START_FEN))
    }

    @Test fun convertsUciLinesToSan() {
        assertEquals(listOf("e4", "e5", "Nf3"), ChessSupport.uciLineToSan(ChessSupport.START_FEN, listOf("e2e4", "e7e5", "g1f3")))
        // stops at the first illegal move
        assertEquals(listOf("e4"), ChessSupport.uciLineToSan(ChessSupport.START_FEN, listOf("e2e4", "e2e4")))
    }

    @Test fun placementParsingAndSquareIndex() {
        val cells = ChessSupport.placement(ChessSupport.START_FEN)
        assertEquals('r', cells[0])
        assertEquals('K', cells[ChessSupport.squareIndex("e1")])
        assertEquals('k', cells[ChessSupport.squareIndex("e8")])
        assertEquals(' ', cells[ChessSupport.squareIndex("e4")])
        assertEquals(0, ChessSupport.squareIndex("a8"))
        assertEquals(63, ChessSupport.squareIndex("h1"))
    }

    @Test fun sideToMoveFromFen() {
        assertEquals(app.chesslab.domain.Color.WHITE, ChessSupport.sideToMove(ChessSupport.START_FEN))
        assertEquals(app.chesslab.domain.Color.BLACK, ChessSupport.sideToMove("8/8/8/8/8/8/8/K6k b - - 0 1"))
    }
}
