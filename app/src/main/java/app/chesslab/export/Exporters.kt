package app.chesslab.export

import app.chesslab.domain.Aggregate
import app.chesslab.domain.MetricConfig
import app.chesslab.domain.MoveLabel
import app.chesslab.domain.MoveMetric
import app.chesslab.domain.Score
import app.chesslab.domain.ScoreKind
import java.util.Locale

/** Removes anything that looks like a Lichess token or bearer header from text shown or exported. */
object Redactor {
    private val patterns = listOf(
        Regex("lip_[A-Za-z0-9]+"),
        Regex("lio_[A-Za-z0-9]+"),
        Regex("(?i)bearer\\s+[A-Za-z0-9_\\-.]+"),
    )

    fun redact(text: String): String = patterns.fold(text) { acc, r -> r.replace(acc, "[redacted]") }
}

data class ExportPly(
    val ply: Int,
    val san: String,
    val uci: String,
    val clockAfterCs: Int?,
    val moveTimeCs: Int?,
    /** Evaluation after the move, White's perspective (top line of the resulting position). */
    val evalAfter: Score?,
    val bestSan: String?,
    val metric: MoveMetric?,
)

data class ExportGame(
    val gameId: String,
    val url: String,
    val white: String,
    val black: String,
    val whiteElo: Int?,
    val blackElo: Int?,
    val result: String,
    val dateUtc: String, // yyyy.MM.dd
    val timeUtc: String, // HH:mm:ss
    val eco: String?,
    val opening: String?,
    val timeControl: String?,
    val termination: String,
    val rated: Boolean,
    val speed: String,
    val userColor: String,
    val engine: String?,
    val budgetKey: String?,
    val metricVersion: String?,
    val plies: List<ExportPly>,
)

object Exporters {

    private fun f(x: Double?, digits: Int = 3): String = if (x == null) "–" else String.format(Locale.US, "%.${digits}f", x)
    private fun pct(x: Double?, digits: Int = 1): String = if (x == null) "–" else String.format(Locale.US, "%.${digits}f%%", x * 100)

    private fun esc(v: String) = v.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun evalTag(s: Score): String = when (s.kind) {
        ScoreKind.CP -> String.format(Locale.US, "%.2f", s.value / 100.0)
        ScoreKind.MATE -> "#${s.value}"
    }

    private fun clk(cs: Int): String {
        val total = cs / 100
        val tenths = (cs % 100) / 10
        return String.format(Locale.US, "%d:%02d:%02d.%d", total / 3600, (total % 3600) / 60, total % 60, tenths)
    }

    private fun nag(label: MoveLabel?): String = when (label) {
        MoveLabel.INACCURACY -> " \$6"
        MoveLabel.MISTAKE -> " \$2"
        MoveLabel.BLUNDER -> " \$4"
        else -> ""
    }

    fun comment(p: ExportPly): String? {
        val parts = ArrayList<String>()
        p.evalAfter?.let { parts += "[%eval ${evalTag(it)}]" }
        p.clockAfterCs?.let { parts += "[%clk ${clk(it)}]" }
        p.metric?.let { m ->
            var s = "${m.label.display} (ES loss ${f(m.lossEs)}, accuracy ${f(m.accuracy, 1)}"
            m.cpl?.let { s += ", CPL ${f(it, 0)}" }
            s += ")"
            if (m.label != MoveLabel.BEST && p.bestSan != null) s += ". Best: ${p.bestSan}"
            m.deltaSharpness?.let { s += ". dSharpness(proxy) ${f(it, 1)}" }
            parts += s
        }
        return if (parts.isEmpty()) null else parts.joinToString(" ").replace("{", "(").replace("}", ")")
    }

    /** Annotated PGN whose comments are derived solely from stored analysis (spec §P0 #13). */
    fun pgn(g: ExportGame): String {
        val sb = StringBuilder()
        fun tag(k: String, v: String?) { if (v != null) sb.append("[$k \"${esc(v)}\"]\n") }
        tag("Event", (if (g.rated) "Rated " else "Casual ") + g.speed + " game")
        tag("Site", g.url)
        tag("Date", g.dateUtc)
        tag("UTCDate", g.dateUtc)
        tag("UTCTime", g.timeUtc)
        tag("Round", "-")
        tag("White", g.white)
        tag("Black", g.black)
        tag("Result", g.result)
        g.whiteElo?.let { tag("WhiteElo", it.toString()) }
        g.blackElo?.let { tag("BlackElo", it.toString()) }
        tag("TimeControl", g.timeControl)
        tag("ECO", g.eco)
        tag("Opening", g.opening)
        tag("Termination", g.termination)
        tag("ChessLabEngine", g.engine)
        tag("ChessLabBudget", g.budgetKey)
        tag("ChessLabMetricVersion", g.metricVersion)
        sb.append('\n')

        val tokens = ArrayList<String>()
        var prevHadComment = true
        for (p in g.plies) {
            val white = p.ply % 2 == 1
            val num = (p.ply + 1) / 2
            val c = comment(p)
            val prefix = when {
                white -> "$num. "
                prevHadComment -> "$num... "
                else -> ""
            }
            tokens += prefix + p.san + nag(p.metric?.label)
            if (c != null) tokens += "{ $c }".split(' ')
            prevHadComment = c != null
        }
        tokens += g.result
        var line = StringBuilder()
        for (t in tokens) {
            if (line.isNotEmpty() && line.length + 1 + t.length > 100) { sb.append(line).append('\n'); line = StringBuilder() }
            if (line.isNotEmpty()) line.append(' ')
            line.append(t)
        }
        sb.append(line).append('\n')
        return sb.toString()
    }

    private fun csv(v: Any?): String {
        val s = v?.toString() ?: ""
        return if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    const val CSV_HEADER = "game_id,ply,player,san,uci,best_uci,best_san,label,loss_es,cpl,accuracy,es_best,es_played,es_source," +
        "sharpness_before,sharpness_after,delta_sharpness,top_two_gap_before,candidate_spread_before,phase,move_time_cs,clock_after_cs,metric_version"

    fun csvRows(g: ExportGame): List<String> = g.plies.mapNotNull { p ->
        val m = p.metric ?: return@mapNotNull null
        listOf(
            g.gameId, p.ply, m.player.name, p.san, p.uci, m.bestUci, p.bestSan, m.label.name,
            m.lossEs, m.cpl, m.accuracy, m.esBest, m.esPlayed, m.esSource.name,
            m.sharpnessBefore, m.sharpnessAfter, m.deltaSharpness, m.topTwoGapBefore, m.candidateSpreadBefore,
            m.phase.name, p.moveTimeCs, p.clockAfterCs, g.metricVersion,
        ).joinToString(",") { csv(it) }
    }

    fun csv(games: List<ExportGame>): String = (listOf(CSV_HEADER) + games.flatMap { csvRows(it) }).joinToString("\n") + "\n"

    /** Human-readable report. [agg] covers the user's own moves in this game. */
    fun report(g: ExportGame, agg: Aggregate, critical: List<ExportPly>, cfg: MetricConfig): String {
        val sb = StringBuilder()
        sb.appendLine("# Chess Lab report: ${g.white} vs ${g.black}")
        sb.appendLine()
        sb.appendLine("- Game: ${g.url}")
        sb.appendLine("- Date (UTC): ${g.dateUtc} ${g.timeUtc}")
        sb.appendLine("- Result: ${g.result} (${g.termination}); you played ${g.userColor.lowercase()}")
        sb.appendLine("- Opening: ${listOfNotNull(g.eco, g.opening).joinToString(" ").ifEmpty { "unknown" }}")
        sb.appendLine("- Time control: ${g.timeControl ?: "unknown"} (${g.speed}, ${if (g.rated) "rated" else "casual"})")
        sb.appendLine()
        sb.appendLine("## Analysis settings")
        sb.appendLine("- Engine: ${g.engine ?: "not analysed"}")
        sb.appendLine("- Budget/options: ${g.budgetKey ?: "–"}")
        sb.appendLine("- Metric version: ${g.metricVersion ?: "–"} (proposed Chess Lab definitions, not Lichess accuracy)")
        sb.appendLine()
        sb.appendLine("## Your moves (${agg.moves} analysed)")
        sb.appendLine("- Game accuracy (mean of move accuracies): ${f(agg.meanMoveAccuracy, 1)}")
        sb.appendLine("- Median move accuracy: ${f(agg.medianMoveAccuracy, 1)}")
        sb.appendLine("- Average expected-score loss: ${f(agg.avgLossEs)}")
        sb.appendLine("- Average CPL: ${f(agg.avgCpl, 0)} (${agg.cplMoves} comparable non-mate moves)")
        sb.appendLine("- Moves within 0.01 ES loss: ${pct(agg.within001Rate)}")
        sb.appendLine("- Inaccuracies / mistakes / blunders: ${pct(agg.inaccuracyRate)} / ${pct(agg.mistakeRate)} / ${pct(agg.blunderRate)} of moves")
        sb.appendLine("- Mean sharpness proxy after your moves: ${f(agg.meanSharpness, 1)}; net change per move: ${f(agg.netSharpnessChange, 1)} (${agg.sharpnessMoves} moves)")
        sb.appendLine("- Expected score from native WDL for ${pct(agg.wdlShare, 0)} of moves (rest use a labelled logistic approximation)")
        sb.appendLine()
        sb.appendLine("## Critical moments")
        if (critical.isEmpty()) sb.appendLine("None found at the current thresholds.")
        for (p in critical.take(8)) {
            val m = p.metric ?: continue
            val moveNo = (p.ply + 1) / 2
            val dots = if (p.ply % 2 == 1) "." else "..."
            sb.appendLine("- $moveNo$dots ${p.san}: ${m.label.display}, ES loss ${f(m.lossEs)}" + (p.bestSan?.let { " – best was $it" } ?: ""))
        }
        sb.appendLine()
        sb.appendLine("## Definitions")
        sb.appendLine("- Expected score ES = W + 0.5·D from the engine's native WDL (side-to-move normalised to the player).")
        sb.appendLine("- Loss_ES = max(0, ES_best − ES_played); accuracy = 100·(1 − Loss_ES)^${cfg.accuracyQ}.")
        sb.appendLine("- Labels by Loss_ES: excellent ≤ ${cfg.excellentMax}, good ≤ ${cfg.goodMax}, inaccuracy ≤ ${cfg.inaccuracyMax}, mistake ≤ ${cfg.mistakeMax}, blunder above.")
        sb.appendLine("- Sharpness proxy A = 100 × stdev of candidate expected scores (MultiPV). It is a proxy, not LCZero Live's sharpness.")
        return sb.toString()
    }
}
