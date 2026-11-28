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

    @Test fun recognisesCarlsbadAndItsPlan() {
        val p = Pos.fromFen("r1bq1rk1/pp1nbppp/2p2n2/3p2B1/3P4/2NBP3/PP3PPP/R2QK1NR w KQ - 0 8")
        val s = Principles.structure(p)
        assertTrue(s?.name, s?.name == "Carlsbad structure")
        assertTrue(s!!.whitePlan.contains("minority attack"))
    }

    @Test fun bookMoveIsAnnotatedAsTheory() {
        val before = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        val after = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1"
        val book = BookInfo(2_000_000, listOf(BookMove("e2e4", "e4", 900_000), BookMove("d2d4", "d4", 800_000)), "King's Pawn Game", "e2e4")
        val c = Commentary.comment(MoveFacts(1, Color.WHITE, "e4", "e2e4", before, after, GamePhase.OPENING, MoveLabel.BEST, 0.0, 100.0, 0.53, 0.53,
            null, null, null, null, null, null, false, null, book = book))
        assertTrue(c.headline, c.headline.startsWith("Book move"))
        assertTrue(c.annotation.toString(), c.annotation.first().contains("main line"))
        assertTrue(c.annotation.any { it.contains("King's Pawn Game") })
    }

    @Test fun principleIsNotRepeated() {
        val start = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        val a1 = "rnbqkbnr/pppppppp/8/8/8/5N2/PPPPPPPP/RNBQKB1R b KQkq - 1 1"
        val a2 = "rnbqkb1r/pppppppp/5n2/8/8/5N2/PPPPPPPP/RNBQKB1R w KQkq - 2 2"
        val a3 = "rnbqkb1r/pppppppp/5n2/8/8/2N2N2/PPPPPPPP/R1BQKB1R b KQkq - 3 2"
        val line = EngineLine(listOf("e7e5"), listOf("e5"), 20, null)
        val facts = listOf(
            MoveFacts(1, Color.WHITE, "Nf3", "g1f3", start, a1, GamePhase.OPENING, MoveLabel.BEST, 0.0, 100.0, 0.53, 0.53, null, line, null, null, null, null, false, null),
            MoveFacts(2, Color.BLACK, "Nf6", "g8f6", a1, a2, GamePhase.OPENING, MoveLabel.BEST, 0.0, 100.0, 0.53, 0.53, null, line, null, null, null, null, false, "g1f3"),
            MoveFacts(3, Color.WHITE, "Nc3", "b1c3", a2, a3, GamePhase.OPENING, MoveLabel.BEST, 0.0, 100.0, 0.53, 0.53, null, line, null, null, null, null, false, "g8f6"),
        )
        val r = Story.build(GameMeta("A", "B", null, null, "*", "started", null, null, "blitz"), facts, 3)
        val whitePrinciples = listOf(1, 3).mapNotNull { r.comments[it]?.principleId }
        assertTrue(whitePrinciples.toString(), whitePrinciples.size == whitePrinciples.distinct().size)
    }

    @Test fun explainsWhyBestMoveIsBest() {
        val before = "8/p4k1p/6p1/N1b2n2/5PKP/8/8/8 w - - 0 40"
        val after = "8/p4k1p/2N3p1/2b2n2/5PKP/8/8/8 b - - 1 40"
        val c = Commentary.comment(MoveFacts(79, Color.WHITE, "Nc6", "a5c6", before, after, GamePhase.ENDGAME, MoveLabel.BEST, 0.0, 100.0, 0.01, 0.01,
            EngineLine("a5c6 h7h5".split(" "), "Nc6 h5+".split(" "), -600, null),
            EngineLine("h7h5 g4h3 f7f6".split(" "), "h5+ Kh3 Kf6".split(" "), -650, null),
            0.05, 1, 500, 3000, false, "c5d4", second = EngineLine("a5b7 c5e7 g4f3".split(" "), "Nb7 Be7 Kf3".split(" "), -700, null)))
        assertTrue(c.annotation.toString(), c.annotation.first().contains("passed pawn on a7"))
        assertTrue(c.isKey)
        assertTrue(c.plans.isNotEmpty())
        assertTrue(c.structure.any { it.contains("passed pawn on a7") })
    }
}
