package app.chesslab.insight

import app.chesslab.domain.Color
import app.chesslab.domain.GamePhase
import app.chesslab.domain.MoveLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightTest {
    private val start = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    @Test fun playsSpecialMoves() {
        val castle = Pos.fromFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1").play("e1g1")!!
        assertEquals('K', castle.at(Pos.index("g1")))
        assertEquals('R', castle.at(Pos.index("f1")))
        assertTrue(castle.isEmpty(Pos.index("h1")))
        val ep = Pos.fromFen("4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 1").play("e5d6")!!
        assertTrue(ep.isEmpty(Pos.index("d5")))
        val promo = Pos.fromFen("4k3/P7/8/8/8/8/8/4K3 w - - 0 1").play("a7a8q")!!
        assertEquals('Q', promo.at(Pos.index("a8")))
        assertEquals(null, Pos.fromFen(start).play("e7e5")) // wrong side to move
    }

    @Test fun featuresSeePassedAndIsolatedPawns() {
        val p = Pos.fromFen("4k3/8/8/3P4/8/8/P4PPP/4K3 w - - 0 1")
        val f = Features.of(p).white
        assertTrue(Pos.index("d5") in f.passed)
        assertTrue(Pos.index("a2") in f.isolated)
        assertTrue(Pos.index("d5") in f.isolated)
    }

    @Test fun detectsForkAndHangingPiece() {
        // Knight on c7 forks king on e8 and rook on a8.
        val p = Pos.fromFen("r3k3/2N5/8/8/8/8/8/4K3 b - - 0 1")
        val fork = Tactics.fork(p, Pos.index("c7"))
        assertNotNull(fork)
        assertEquals(2, fork!!.size)
        val hang = Pos.fromFen("4k3/8/8/3q4/4P3/8/8/4K3 b - - 0 1")
        assertTrue(Tactics.hanging(hang, Color.BLACK).any { it.target == Pos.index("d5") })
    }

    @Test fun detectsPin() {
        val p = Pos.fromFen("4k3/4n3/8/8/8/8/8/4R1K1 w - - 0 1")
        val pins = Tactics.pins(p, Color.WHITE)
        assertTrue(pins.any { it.pinned == Pos.index("e7") && !it.skewer })
    }

    @Test fun lineOutcomeCountsMaterial() {
        // Black queen takes an undefended rook.
        val p = Pos.fromFen("4k3/8/8/3q4/8/8/8/R3K3 b - - 0 1")
        val o = Tactics.outcome(p, listOf("d5a2", "e1d1", "a2a1"), Color.BLACK)
        assertEquals(5, o.materialDelta)
        assertEquals(listOf('r'), o.lostByOpponent)
    }

    @Test fun describesDevelopmentAndCastling() {
        val (d, m) = Commentary.describe(Pos.fromFen(start), "g1f3", "Nf3", Color.WHITE, GamePhase.OPENING)
        assertTrue(d, d.contains("develops the knight"))
        assertTrue(Motif.DEVELOPMENT in m)
        val (c, _) = Commentary.describe(Pos.fromFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1"), "e1g1", "O-O", Color.WHITE, GamePhase.MIDDLEGAME)
        assertTrue(c.contains("castles kingside"))
    }

    @Test fun commentsOnBlunderThatAllowsMate() {
        // 1.e4 e5 2.Bc4 Nc6 3.Qh5 Nf6?? 4.Qxf7#
        val before = "r1bqkbnr/pppp1ppp/2n5/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR b KQkq - 3 3"
        val after = "r1bqkb1r/pppp1ppp/2n2n2/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR w KQkq - 4 4"
        val f = MoveFacts(
            ply = 6, mover = Color.BLACK, san = "Nf6", uci = "g8f6", fenBefore = before, fenAfter = after,
            phase = GamePhase.OPENING, label = MoveLabel.BLUNDER, lossEs = 0.45, accuracy = 30.0,
            esBeforeWhite = 0.55, esAfterWhite = 1.0,
            best = EngineLine(listOf("g7g6", "h5f3"), listOf("g6", "Qf3"), 40, null),
            reply = EngineLine(listOf("h5f7"), listOf("Qxf7#"), null, 1),
            topTwoGap = 0.1, playedRank = null, moveTimeCs = 150, clockAfterCs = 50000, timeTrouble = false, prevUci = "d1h5",
        )
        val c = Commentary.comment(f)
        assertEquals("Overlooks a mating attack", c.headline)
        assertEquals("??", c.symbol)
        assertTrue(c.body.toString(), c.body.any { it.contains("Correct was g6") })
        assertTrue(c.body.any { it.contains("4. Qxf7#") })
        assertTrue(c.arrows.any { it.kind == ArrowKind.BEST })
        assertFalse(c.picture.isEmpty())

        val report = Story.build(GameMeta("A", "B", 1500, 1500, "1-0", "mate", "Italian Game", "C50", "blitz"), listOf(f), 7)
        assertTrue(report.story.turningPoints.isNotEmpty())
        assertTrue(report.story.lessons.getValue(Color.BLACK).any { it.startsWith("King safety") })
    }

    @Test fun commentsOnMaterialLoss() {
        // White plays Qd1-d5?? into the e6 pawn's attack.
        val before = "4k3/8/4p3/8/8/8/8/3QK3 w - - 0 1"
        val after = "4k3/8/4p3/3Q4/8/8/8/4K3 b - - 1 1"
        val f = MoveFacts(
            1, Color.WHITE, "Qd5", "d1d5", before, after, GamePhase.ENDGAME, MoveLabel.BLUNDER, 0.6, 10.0, 0.99, 0.01,
            EngineLine(listOf("d1d4"), listOf("Qd4"), 900, null), EngineLine(listOf("e6d5", "e1d2"), listOf("exd5", "Kd2"), -100, null),
            0.0, null, null, null, false, null,
        )
        val c = Commentary.comment(f)
        assertTrue(c.headline, c.headline.contains("Drops the queen"))
        assertTrue(c.marks.any { it.square == Pos.index("d5") })
    }
}
