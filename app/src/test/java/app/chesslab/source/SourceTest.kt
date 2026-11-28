package app.chesslab.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceTest {
    @Test fun parsesLichessLinks() {
        assertEquals(GameLink.Lichess("abcdEFGH", null, null), GameLinks.parse("https://lichess.org/abcdEFGH"))
        assertEquals(GameLink.Lichess("abcdEFGH", "black", 23), GameLinks.parse("https://lichess.org/abcdEFGH/black#23"))
        assertEquals(GameLink.Lichess("abcdEFGH", null, null), GameLinks.parse("lichess.org/abcdEFGHijkl"))
        assertEquals(GameLink.Lichess("abcdEFGH", null, null), GameLinks.parse("abcdEFGH"))
        assertNull(GameLinks.parse("https://lichess.org/study/abcdEFGH"))
        assertNull(GameLinks.parse("https://lichess.org/@/someone"))
        assertNull(GameLinks.parse("hello"))
    }

    @Test fun parsesChessComLinks() {
        assertEquals(GameLink.ChessCom("123456789", false), GameLinks.parse("https://www.chess.com/game/live/123456789"))
        assertEquals(GameLink.ChessCom("987", true), GameLinks.parse("https://www.chess.com/game/daily/987"))
        assertEquals(GameLink.ChessCom("555", false), GameLinks.parse("https://www.chess.com/live/game/555?username=x"))
        assertEquals(GameLink.ChessCom("42", false), GameLinks.parse("https://www.chess.com/analysis/game/live/42"))
    }

    private val pgn = """
        [Event "Live Chess"]
        [Site "Chess.com"]
        [Date "2024.03.05"]
        [White "alice"]
        [Black "Bob"]
        [Result "0-1"]
        [WhiteElo "1500"]
        [BlackElo "1520"]
        [TimeControl "600+5"]
        [ECOUrl "https://www.chess.com/openings/Italian-Game-Two-Knights-Defense-4.d3"]
        [Termination "Bob won by checkmate"]

        1. e4 {[%clk 0:10:00]} 1... e5 {[%clk 0:09:58.5]} 2. Bc4 (2. Nf3 Nc6) {[%clk 0:09:55]} 2... Nc6 {[%clk 0:09:50]}
        3. Qh5?! {[%clk 0:09:40]} 3... Nf6?? $4 {[%clk 0:09:30]} 4. Qxf7# {[%clk 0:09:20]} 0-1
    """.trimIndent()

    @Test fun parsesPgnWithClocksCommentsAndVariations() {
        val g = PgnParser.parse(pgn)
        assertEquals(listOf("e4", "e5", "Bc4", "Nc6", "Qh5", "Nf6", "Qxf7#"), g.sanMoves)
        assertEquals(listOf(60000, 59850, 59500, 59000, 58000, 57000, 56000), g.clocksCs)
        assertEquals("alice", g.tags["White"])
        val game = PgnParser.toGame(g, "pgn-", null)
        assertEquals("black", game.winner)
        assertEquals("mate", game.status)
        assertEquals(600, game.initialSec)
        assertEquals(5, game.incrementSec)
        assertEquals("rapid", game.speed)
        assertEquals("Italian Game Two Knights Defense", game.openingName)
        assertTrue(game.id.startsWith("pgn-"))
        assertEquals("0-1", game.result)
    }

    @Test fun pgnWithoutHeadersOrClocks() {
        val g = PgnParser.parse("1.d4 d5 2.c4 e6 3.Nc3 *")
        assertEquals(listOf("d4", "d5", "c4", "e6", "Nc3"), g.sanMoves)
        assertTrue(g.clocksCs.isEmpty())
    }
}
