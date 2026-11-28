package app.chesslab.domain

/** Builds a candidate whose White-perspective expected score is exactly [whiteEs] (via native WDL). */
fun cand(rank: Int, uci: String, whiteEs: Double, cp: Int = 0, mate: Int? = null, withWdl: Boolean = true): Candidate {
    val w = Math.round(whiteEs * 1000).toInt()
    return Candidate(
        rank = rank, uci = uci, pv = listOf(uci),
        whiteScore = if (mate != null) Score(ScoreKind.MATE, mate) else Score(ScoreKind.CP, cp),
        whiteWdl = if (withWdl) Wdl(w, 0, 1000 - w) else null,
        depth = 16, selDepth = 20, nodes = 1000, timeMs = 10,
    )
}

fun pa(side: Color, vararg c: Candidate, budget: String = "d16", fen: String = "x") =
    PositionAnalysis(fen, side, c.toList(), budget, "SF test")
