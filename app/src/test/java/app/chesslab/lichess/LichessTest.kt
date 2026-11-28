package app.chesslab.lichess

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class LichessTest {
    private val game1 = """{"id":"aaaaaaaa","rated":true,"variant":"standard","speed":"blitz","createdAt":1700000300000,"status":"mate","winner":"white","players":{"white":{"user":{"name":"Deep","id":"deep"},"rating":1500,"ratingDiff":5,"analysis":{"inaccuracy":1,"mistake":0,"blunder":0,"acpl":20,"accuracy":91}},"black":{"user":{"name":"Opp","id":"opp"},"rating":1480,"ratingDiff":-5}},"opening":{"eco":"C20","name":"King's Pawn Game","ply":2},"moves":"e4 e5 Qh5","clocks":[18000,18000,17900],"clock":{"initial":180,"increment":2,"totalTime":260},"pgn":"[Event \"x\"]\n\n1. e4 e5 2. Qh5 *"}"""
    private val game2 = """{"id":"bbbbbbbb","rated":false,"variant":"standard","speed":"rapid","createdAt":1700000200000,"status":"draw","players":{"white":{"aiLevel":3,"rating":1400},"black":{"user":{"name":"Deep","id":"deep"},"rating":1510}},"moves":"d4 d5"}"""

    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun client(sleeps: MutableList<Long> = mutableListOf()) =
        LichessClient(baseUrl = server.url("/").toString().trimEnd('/'), sleeper = { sleeps += it })

    @Test fun parsesGameFields() {
        val g = LichessParser.parse(game1)!!
        assertEquals("aaaaaaaa", g.id)
        assertEquals("Deep", g.whiteName)
        assertEquals(1500, g.whiteRating)
        assertEquals(91, g.whiteAccuracy)
        assertNull(g.blackAccuracy)
        assertEquals("1-0", g.result)
        assertEquals(listOf("e4", "e5", "Qh5"), g.moves)
        assertEquals(listOf(18000, 18000, 17900), g.clocksCs)
        assertEquals(180, g.initialSec)
        assertEquals(2, g.incrementSec)
        assertEquals("C20", g.eco)
        assertTrue(g.pgn!!.contains("1. e4"))
    }

    @Test fun parsesAiOpponentAndMissingFields() {
        val g = LichessParser.parse(game2)!!
        assertEquals("Stockfish level 3", g.whiteName)
        assertEquals("Deep", g.blackName)
        assertEquals("1/2-1/2", g.result)
        assertTrue(g.clocksCs.isEmpty())
        assertNull(g.initialSec)
        assertNull(g.eco)
    }

    @Test fun blankLineIsNullAndGarbageThrows() {
        assertNull(LichessParser.parse("   "))
        try { LichessParser.parse("{not json"); fail("expected exception") } catch (e: Exception) { /* ok */ }
    }

    @Test fun accountVerificationSendsBearerHeaderAndNeverPutsTokenInUrl() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"id":"deep","username":"Deep"}"""))
        val acc = client().account("lip_secret123")
        assertEquals("Deep", acc.username)
        val req = server.takeRequest()
        assertEquals("Bearer lip_secret123", req.getHeader("Authorization"))
        assertFalse(req.path!!.contains("lip_secret123"))
        assertEquals("/api/account", req.path)
        assertTrue(req.getHeader("User-Agent")!!.startsWith("ChessLab/"))
    }

    @Test fun httpErrorsMapToActionableKinds() = runBlocking {
        for ((code, kind) in listOf(401 to LichessErrorKind.UNAUTHORIZED, 403 to LichessErrorKind.FORBIDDEN, 503 to LichessErrorKind.SERVER)) {
            server.enqueue(MockResponse().setResponseCode(code))
            try { client().account("t"); fail("expected failure for $code") } catch (e: LichessException) {
                assertEquals(kind, e.kind)
                assertFalse(e.message!!.contains("Bearer"))
            }
        }
    }

    @Test fun streamsNdjsonSkipsMalformedLinesAndKeepsGoodOnes() = runBlocking {
        server.enqueue(MockResponse().setBody("$game1\n{broken\n\n$game2\n"))
        val got = mutableListOf<String>()
        val r = client().streamGames("t", "Deep", GameQuery(max = 10), onGame = { got += it.id })
        assertEquals(listOf("aaaaaaaa", "bbbbbbbb"), got)
        assertEquals(1, r.malformed)
        val req = server.takeRequest()
        assertEquals("application/x-ndjson", req.getHeader("Accept"))
        assertTrue(req.path!!.startsWith("/api/games/user/Deep?"))
        assertTrue(req.path!!.contains("max=10"))
        assertTrue(req.path!!.contains("clocks=true"))
        assertFalse(req.path!!.contains("token"))
    }

    @Test fun rateLimitWaitsForRetryAfterThenSucceeds() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "7"))
        server.enqueue(MockResponse().setBody(game1 + "\n"))
        val sleeps = mutableListOf<Long>()
        val got = mutableListOf<String>()
        client(sleeps).streamGames("t", "Deep", GameQuery(max = 5), onGame = { got += it.id })
        assertEquals(listOf(7000L), sleeps)
        assertEquals(listOf("aaaaaaaa"), got)
        assertEquals(2, server.requestCount)
    }

    @Test fun persistentRateLimitGivesUpWithRateLimitedError() = runBlocking {
        repeat(4) { server.enqueue(MockResponse().setResponseCode(429)) }
        try {
            client().streamGames("t", "Deep", GameQuery(max = 5), onGame = {}, maxAttempts = 3)
            fail("expected failure")
        } catch (e: LichessException) {
            assertEquals(LichessErrorKind.RATE_LIMITED, e.kind)
        }
    }
}
