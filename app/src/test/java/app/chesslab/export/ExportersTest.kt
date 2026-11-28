package app.chesslab.export

import app.chesslab.domain.Color
import app.chesslab.domain.EsSource
import app.chesslab.domain.GamePhase
import app.chesslab.domain.MetricConfig
import app.chesslab.domain.MoveLabel
import app.chesslab.domain.MoveMetric
import app.chesslab.domain.Score
import app.chesslab.domain.ScoreKind
import app.chesslab.domain.Stats
import app.chesslab.domain.GameRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportersTest {
    private val cfg = MetricConfig()

    private fun metric(ply: Int, label: MoveLabel, loss: Double, cpl: Double? = 40.0) = MoveMetric(
        ply, if (ply % 2 == 1) Color.WHITE else Color.BLACK, "e2e4", "g1f3", 0.6, 0.6 - loss, EsSource.WDL, loss, cpl,
        100.0 * (1 - loss) * (1 - loss), label, null, 12.0, 20.0, 8.0, 0.1, 0.2, GamePhase.OPENING, false,
    )

    private fun game(): ExportGame = ExportGame(
        gameId = "abc12345", url = "https://lichess.org/abc12345", white = "me", black = "opp \"quoted\"",
        whiteElo = 1500, blackElo = 1480, result = "1-0", dateUtc = "2026.11.01", timeUtc = "10:00:00",
        eco = "C20", opening = "King's Pawn Game", timeControl = "180+2", termination = "mate", rated = true, speed = "blitz",
        userColor = "WHITE", engine = "Stockfish 17.1", budgetKey = "d16/mpv3/t2/h64", metricVersion = "cl-metrics-1",
        plies = listOf(
            ExportPly(1, "e4", "e2e4", 17900, 300, Score(ScoreKind.CP, 31), null, metric(1, MoveLabel.BEST, 0.0, 0.0)),
            ExportPly(2, "e5", "e7e5", 17850, 200, Score(ScoreKind.CP, 28), "c5", metric(2, MoveLabel.MISTAKE, 0.07)),
            ExportPly(3, "Qh5", "d1h5", 17000, null, Score(ScoreKind.MATE, 3), "Nf3", metric(3, MoveLabel.BLUNDER, 0.3, null)),
        ),
    )

    @Test fun pgnHasHeadersMovesCommentsAndNags() {
        val raw = Exporters.pgn(game())
        val pgn = raw.replace('\n', ' ').replace(Regex(" +"), " ")
        assertTrue(pgn.contains("[White \"me\"]"))
        assertTrue(pgn.contains("[Black \"opp \\\"quoted\\\"\"]"))
        assertTrue(pgn.contains("[ChessLabEngine \"Stockfish 17.1\"]"))
        assertTrue(pgn.contains("1. e4 { [%eval 0.31] [%clk 0:02:59.0] Best (ES loss 0.000"))
        // black's move after a comment uses the "1..." form and carries the ?? / ? NAGs
        assertTrue(pgn.contains("1... e5 \$2 {"))
        assertTrue(pgn.contains("2. Qh5 \$4 {"))
        assertTrue(pgn.contains("[%eval #3]"))
        assertTrue(pgn.contains("Best: c5"))
        assertTrue(pgn.trimEnd().endsWith("1-0"))
        assertTrue(raw.lines().all { it.length <= 130 })
    }

    @Test fun missingClockIsOmittedNotInvented() {
        val c = Exporters.comment(ExportPly(1, "e4", "e2e4", null, null, null, null, null))
        assertEquals(null, c)
        val c2 = Exporters.comment(ExportPly(1, "e4", "e2e4", null, null, Score(ScoreKind.CP, -150), null, null))!!
        assertEquals("[%eval -1.50]", c2)
    }

    @Test fun commentNeverContainsBraces() {
        val p = ExportPly(1, "e4", "e2e4", null, null, null, "N{x}", metric(1, MoveLabel.MISTAKE, 0.07))
        val c = Exporters.comment(p)!!
        assertFalse(c.contains("{") || c.contains("}"))
    }

    @Test fun csvHasHeaderAndOneRowPerAnalysedMoveWithEmptyForMissing() {
        val csv = Exporters.csv(listOf(game())).trim().lines()
        assertEquals(Exporters.CSV_HEADER, csv[0])
        assertEquals(4, csv.size)
        val cols = Exporters.CSV_HEADER.split(',').size
        assertTrue(csv.drop(1).all { it.split(',').size == cols })
        assertTrue(csv[3].contains("BLUNDER"))
        assertTrue(csv[3].split(',')[9] == "") // cpl missing for a mate transition => empty, not 0
    }

    @Test fun reportListsCriticalMomentsAndDefinitions() {
        val g = game()
        val moves = g.plies.mapNotNull { it.metric }.filter { it.player == Color.WHITE }
        val agg = Stats.aggregate(listOf(GameRecord("abc12345", Color.WHITE, 1.0, "blitz", true, "C20", null, 0L, null, moves)), cfg)
        val crit = g.plies.filter { it.metric?.label == MoveLabel.BLUNDER }
        val r = Exporters.report(g, agg, crit, cfg)
        assertTrue(r.contains("Critical moments"))
        assertTrue(r.contains("2. Qh5: Blunder"))
        assertTrue(r.contains("Stockfish 17.1"))
        assertTrue(r.contains("not Lichess accuracy"))
    }

    @Test fun redactorRemovesTokens() {
        val s = Redactor.redact("failed with Authorization: Bearer lip_AbCd1234xyz and token lip_ZZZZ9999 end")
        assertFalse(s.contains("lip_"))
        assertFalse(s.contains("AbCd1234xyz"))
        assertTrue(s.contains("[redacted]"))
        assertEquals("nothing here", Redactor.redact("nothing here"))
    }
}
