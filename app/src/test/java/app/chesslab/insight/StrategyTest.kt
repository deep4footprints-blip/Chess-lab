package app.chesslab.insight

import app.chesslab.domain.Color
import app.chesslab.domain.GamePhase
import app.chesslab.domain.MoveLabel
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyTest {
    @Test fun findsBackwardPawnAndHole() {
        // Black pawn d6 with c5/e5 ahead of it; White pawn c4 controls d5 -> d6 backward, d5 a hole.
        val p = Pos.fromFen("4k3/8/3p4/2p1p3/2P1P3/8/8/4K3 w - - 0 1")
        assertTrue(Pos.index("d6") in Strategy.backward(p, Color.BLACK))
        assertTrue(Pos.index("d5") in Strategy.holes(p, Color.BLACK))
        val notes = Strategy.structure(p, Color.BLACK, Features.of(p))
        assertTrue(notes.toString(), notes.any { it.contains("backward") })
    }

    @Test fun contrastExplainsPassedPawn() {
        val withPasser = Pos.fromFen("4k3/8/8/3P4/8/8/8/4K3 w - - 0 1")
        val without = Pos.fromFen("4k3/3p4/8/3P4/8/8/8/4K3 w - - 0 1")
        val r = Strategy.contrast(Color.WHITE, withPasser, without)
        assertTrue(r.toString(), r.any { it.contains("passed pawn on the d-file") })
    }

    @Test fun ratesRookOnOpenFile() {
        val p = Pos.fromFen("4k3/pp6/8/8/8/8/PP6/3RK3 w - - 0 1")
        val best = Strategy.pieces(p, Color.WHITE, endgame = false).first()
        assertTrue(best.good, best.good!!.contains("open d-file"))
    }

    @Test fun explainsWhyBestMoveIsBest() {
        val before = "8/p4k1p/6p1/N1b2n2/5PKP/8/8/8 w - - 0 40"
        val after = "8/p4k1p/2N3p1/2b2n2/5PKP/8/8/8 b - - 1 40"
        val c = Commentary.comment(MoveFacts(79, Color.WHITE, "Nc6", "a5c6", before, after, GamePhase.ENDGAME, MoveLabel.BEST, 0.0, 100.0, 0.01, 0.01,
            EngineLine("a5c6 h7h5".split(" "), "Nc6 h5+".split(" "), -600, null),
            EngineLine("h7h5 g4h3 f7f6".split(" "), "h5+ Kh3 Kf6".split(" "), -650, null),
            0.05, 1, 500, 3000, false, "c5d4", second = EngineLine("a5b7 c5e7 g4f3".split(" "), "Nb7 Be7 Kf3".split(" "), -700, null)))
        assertTrue(c.whatItDoes, c.whatItDoes.contains("passed pawn on a7"))
        assertTrue(c.why.toString(), c.why.any { it.startsWith("Why it's best") && it.contains("Nb7") })
        assertTrue(c.plans.isNotEmpty())
        assertTrue(c.structure.any { it.contains("passed pawn on a7") })
    }
}
