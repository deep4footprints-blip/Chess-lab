package app.chesslab

import app.chesslab.chess.End
import app.chesslab.chess.Move
import app.chesslab.chess.Position
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RulesTest {
    private fun perft(p: Position, d: Int): Long = if (d == 1) p.legalMoves.size.toLong() else p.legalMoves.sumOf { perft(p.play(it), d - 1) }

    /** Published move counts: any mistake in castling, en passant, pins or promotion changes them. */
    @Test fun moveCounts() {
        for ((fen, d, n) in listOf(
            Triple(Position.START, 4, 197281L),
            Triple("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1", 3, 97862L),
            Triple("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1", 5, 674624L),
            Triple("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1", 4, 422333L),
            Triple("rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8", 3, 62379L),
            Triple("r4rk1/1pp1qppp/p1np1n2/2b1p1B1/2B1P1b1/P1NP1N2/1PP1QPPP/R4RK1 w - - 0 10", 3, 89890L),
        )) assertEquals(fen, n, perft(Position.fromFen(fen), d))
    }

    @Test fun notation() {
        fun san(fen: String, uci: String) = Position.fromFen(fen).san(Move.uci(uci))
        assertEquals("Nbd2", san("4k3/8/8/8/8/5N2/8/1N2K3 w - - 0 1", "b1d2"))
        assertEquals("R1a3", san("4k3/8/8/R7/8/8/8/R3K3 w - - 0 1", "a1a3"))
        assertEquals("exd6", san("4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 1", "e5d6"))
        assertEquals("b8=N", san("8/1P2k3/8/8/8/8/8/4K3 w - - 0 1", "b7b8n"))
        assertEquals("O-O-O", san("r3k3/8/8/8/8/8/8/4K3 b q - 0 1", "e8c8"))
        assertEquals("Ra8#", san("6k1/5ppp/8/8/8/8/8/R3K3 w - - 0 1", "a1a8"))
        val p = Position.fromFen("4k3/8/8/8/8/5N2/8/1N2K3 w - - 0 1")
        assertEquals(Move.uci("b1d2"), p.parseSan("Nbd2")); assertNull(p.parseSan("Qd4"))
        assertEquals("Knight to d2", p.describe(Move.uci("b1d2")))
        assertEquals(End.STALEMATE, Position.fromFen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1").end)
        for (f in listOf(Position.START, "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R b Kq - 3 9")) assertEquals(f, Position.fromFen(f).fen())
    }
}
