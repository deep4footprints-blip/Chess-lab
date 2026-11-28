package app.chesslab.domain

/** One analysed game from the user's point of view; [moves] are the user's own moves only. */
data class GameRecord(
    val gameId: String,
    val userColor: Color,
    /** 1.0 win, 0.5 draw, 0.0 loss. */
    val userScore: Double,
    val speed: String,
    val rated: Boolean,
    val eco: String?,
    val openingName: String?,
    val playedAtUtc: Long,
    val opponentRatingDiff: Int?,
    val moves: List<MoveMetric>,
    /** Plies (of the user's moves) played in time trouble; empty when clocks are missing. */
    val timeTroublePlies: Set<Int> = emptySet(),
    val hasClocks: Boolean = false,
)

data class Ratio(val num: Int, val den: Int) {
    val value: Double? get() = if (den == 0) null else num.toDouble() / den
}

/** Aggregate over games. Null means "no data", never a false zero (spec §12). */
data class Aggregate(
    val games: Int,
    val moves: Int,
    val wins: Int,
    val draws: Int,
    val losses: Int,
    val winRateDecisive: Double?,
    val drawRate: Double?,
    val scorePct: Double?,
    /** Each game weighted equally. */
    val meanGameAccuracy: Double?,
    /** Each move weighted equally (long games count more). */
    val meanMoveAccuracy: Double?,
    val medianMoveAccuracy: Double?,
    val avgLossEs: Double?,
    val avgCpl: Double?,
    val cplMoves: Int,
    val inaccuracyRate: Double?,
    val mistakeRate: Double?,
    val blunderRate: Double?,
    val within001Rate: Double?,
    val meanSharpness: Double?,
    val sharpnessMoves: Int,
    val sharpnessCreationRate: Double?,
    val sharpnessReductionRate: Double?,
    val netSharpnessChange: Double?,
    val meanSharpnessCreated: Double?,
    val meanSharpnessReduced: Double?,
    val conversion: Ratio,
    val save: Ratio,
    val timeTroubleErrorRate: Double?,
    val timeTroubleMoves: Int,
    /** Share of moves whose expected score came from native WDL (rest are logistic approximations). */
    val wdlShare: Double?,
    val firstPlayedUtc: Long?,
    val lastPlayedUtc: Long?,
)

object Stats {
    private fun mean(xs: List<Double>): Double? = if (xs.isEmpty()) null else xs.average()

    private fun median(xs: List<Double>): Double? {
        if (xs.isEmpty()) return null
        val s = xs.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }

    fun aggregate(records: List<GameRecord>, cfg: MetricConfig): Aggregate {
        val allMoves = records.flatMap { it.moves }
        val n = allMoves.size
        val wins = records.count { it.userScore == 1.0 }
        val draws = records.count { it.userScore == 0.5 }
        val losses = records.count { it.userScore == 0.0 }
        val decisive = wins + losses

        val gameAccuracies = records.filter { it.moves.isNotEmpty() }.map { r -> r.moves.map { it.accuracy }.average() }
        val cpls = allMoves.mapNotNull { it.cpl }
        val sharp = allMoves.mapNotNull { it.sharpnessAfter }
        val deltas = allMoves.mapNotNull { it.deltaSharpness }
        val thr = cfg.sharpnessDeltaThreshold

        fun rate(count: Int): Double? = if (n == 0) null else count.toDouble() / n

        val winningGames = records.filter { r -> r.moves.any { it.esPlayed >= cfg.clearlyWinningEs || it.esBest >= cfg.clearlyWinningEs } }
        val worseGames = records.filter { r -> r.moves.any { it.esPlayed <= cfg.clearlyWorseEs } }

        val clockRecords = records.filter { it.hasClocks }
        val ttMoves = clockRecords.flatMap { r -> r.moves.filter { it.ply in r.timeTroublePlies } }
        val ttErrors = ttMoves.count { it.label == MoveLabel.MISTAKE || it.label == MoveLabel.BLUNDER }

        return Aggregate(
            games = records.size,
            moves = n,
            wins = wins, draws = draws, losses = losses,
            winRateDecisive = if (decisive == 0) null else wins.toDouble() / decisive,
            drawRate = if (records.isEmpty()) null else draws.toDouble() / records.size,
            scorePct = if (records.isEmpty()) null else records.sumOf { it.userScore } / records.size,
            meanGameAccuracy = mean(gameAccuracies),
            meanMoveAccuracy = mean(allMoves.map { it.accuracy }),
            medianMoveAccuracy = median(allMoves.map { it.accuracy }),
            avgLossEs = mean(allMoves.map { it.lossEs }),
            avgCpl = mean(cpls),
            cplMoves = cpls.size,
            inaccuracyRate = rate(allMoves.count { it.label == MoveLabel.INACCURACY }),
            mistakeRate = rate(allMoves.count { it.label == MoveLabel.MISTAKE }),
            blunderRate = rate(allMoves.count { it.label == MoveLabel.BLUNDER }),
            within001Rate = rate(allMoves.count { it.lossEs <= 0.01 }),
            meanSharpness = mean(sharp),
            sharpnessMoves = deltas.size,
            sharpnessCreationRate = if (deltas.isEmpty()) null else deltas.count { it > thr }.toDouble() / deltas.size,
            sharpnessReductionRate = if (deltas.isEmpty()) null else deltas.count { it < -thr }.toDouble() / deltas.size,
            netSharpnessChange = mean(deltas),
            meanSharpnessCreated = mean(deltas.map { maxOf(0.0, it) }),
            meanSharpnessReduced = mean(deltas.map { maxOf(0.0, -it) }),
            conversion = Ratio(winningGames.count { it.userScore == 1.0 }, winningGames.size),
            save = Ratio(worseGames.count { it.userScore >= 0.5 }, worseGames.size),
            timeTroubleErrorRate = if (ttMoves.isEmpty()) null else ttErrors.toDouble() / ttMoves.size,
            timeTroubleMoves = ttMoves.size,
            wdlShare = if (n == 0) null else allMoves.count { it.esSource == EsSource.WDL }.toDouble() / n,
            firstPlayedUtc = records.minOfOrNull { it.playedAtUtc },
            lastPlayedUtc = records.maxOfOrNull { it.playedAtUtc },
        )
    }

    /** Group records by [key]; every group carries its own sample sizes (games/moves). */
    fun <K> groupBy(records: List<GameRecord>, cfg: MetricConfig, key: (GameRecord) -> K?): Map<K, Aggregate> =
        records.mapNotNull { r -> key(r)?.let { it to r } }
            .groupBy({ it.first }, { it.second })
            .mapValues { aggregate(it.value, cfg) }

    /** Phase breakdown is per move, not per game, so it splits the moves of every record. */
    fun byPhase(records: List<GameRecord>, cfg: MetricConfig): Map<GamePhase, Aggregate> =
        GamePhase.values().associateWith { phase ->
            aggregate(records.map { r -> r.copy(moves = r.moves.filter { it.phase == phase }) }.filter { it.moves.isNotEmpty() }, cfg)
        }.filterValues { it.moves > 0 }
}
