package app.chesslab.domain

data class PlyInput(
    /** 1-based ply: the move that leads from analyses[ply-1] to analyses[ply]. */
    val ply: Int,
    val mover: Color,
    val playedUci: String,
    val phase: GamePhase,
)

object MoveAnalyzer {

    /**
     * Loss for one move. [pre] is the position before the move, [post] the position after it,
     * both analysed with the same engine/options/budget (spec §6).
     *
     * ES_best  = mover's ES for the top line of [pre].
     * ES_played = mover's ES for the top line of [post] (forced equal to ES_best if the played
     *             move IS the top line, so search noise cannot create a loss for a best move).
     */
    fun analyzePly(input: PlyInput, pre: PositionAnalysis, post: PositionAnalysis, cfg: MetricConfig): MoveMetric? {
        val best = pre.top ?: return null
        val postTop = post.top ?: return null
        val mover = input.mover

        val bestEs = Metrics.expectedScore(best, mover, cfg)
        val postEs = Metrics.expectedScore(postTop, mover, cfg)
        val playedIsTop = input.playedUci == best.uci

        val esBest = bestEs.value
        var esPlayed = if (playedIsTop) esBest else postEs.value
        var loss = Metrics.lossEs(esBest, esPlayed)

        // Candidate-line equivalence: a played move that is a stored candidate with
        // practically the same outcome as the top line is not penalised for search noise.
        val playedCand = pre.candidates.firstOrNull { it.uci == input.playedUci }
        if (!playedIsTop && playedCand != null) {
            val candLoss = Metrics.lossEs(esBest, Metrics.expectedScore(playedCand, mover, cfg).value)
            if (candLoss <= cfg.excellentMax && candLoss < loss) {
                loss = candLoss
                esPlayed = esBest - candLoss
            }
        }

        val source = if (bestEs.source == EsSource.WDL && postEs.source == EsSource.WDL) EsSource.WDL else EsSource.LOGISTIC
        val mate = best.whiteScore.kind == ScoreKind.MATE || postTop.whiteScore.kind == ScoreKind.MATE
        val cpl = if (playedIsTop) (if (mate) null else 0.0) else Metrics.cpl(best, postTop, mover)

        val preEs = Metrics.candidateEs(pre, cfg)
        return MoveMetric(
            ply = input.ply,
            player = mover,
            playedUci = input.playedUci,
            bestUci = best.uci,
            esBest = esBest,
            esPlayed = esPlayed,
            esSource = source,
            lossEs = loss,
            cpl = cpl,
            accuracy = Metrics.moveAccuracy(loss, cfg),
            label = Metrics.label(loss, playedIsTop, cfg),
            playedRank = playedCand?.rank,
            sharpnessBefore = Metrics.sharpnessA(pre, cfg),
            sharpnessAfter = Metrics.sharpnessA(post, cfg),
            deltaSharpness = Metrics.deltaSharpness(pre, post, cfg),
            topTwoGapBefore = Metrics.topTwoGap(preEs),
            candidateSpreadBefore = Metrics.candidateSpread(preEs),
            phase = input.phase,
            isMateTransition = mate,
        )
    }

    /** analyses[i] is the position after i plies (analyses[0] = start). Null = missing. */
    fun analyzeGame(inputs: List<PlyInput>, analyses: List<PositionAnalysis?>, cfg: MetricConfig): List<MoveMetric?> =
        inputs.map { input ->
            val pre = analyses.getOrNull(input.ply - 1)
            val post = analyses.getOrNull(input.ply)
            if (pre == null || post == null) null else analyzePly(input, pre, post, cfg)
        }

    /** Critical moments: mistakes/blunders and missed "only moves", most costly first. */
    fun criticalMoments(metrics: List<MoveMetric>, cfg: MetricConfig): List<MoveMetric> =
        metrics.filter {
            it.label == MoveLabel.MISTAKE || it.label == MoveLabel.BLUNDER ||
                (it.label != MoveLabel.BEST && (it.topTwoGapBefore ?: 0.0) >= cfg.onlyMoveGap && it.lossEs > cfg.goodMax)
        }.sortedByDescending { it.lossEs }
}
