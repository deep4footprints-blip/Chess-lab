package app.chesslab

import app.chesslab.chess.Move
import app.chesslab.engine.Line
import app.chesslab.human.Odds
import app.chesslab.review.Kind
import app.chesslab.review.Moment
import app.chesslab.review.Reason

enum class Stage {
    /** Playing the game forward to the next moment. */
    RUNNING,
    /** Your turn: find the move. */
    MOVE,
    CHECKING,
    /** The guess was not it. */
    MISSED,
    /** The move is on the board: say what it is for. */
    WHY,
    ANSWER,
    DONE,
}

/** How one moment went. [found]: first try, no help. [why] is null when there was no reason to ask about. */
data class Result(val found: Boolean, val why: Boolean?)

data class Guide(
    val moments: List<Moment>, val at: Int, val stage: Stage,
    val results: Map<Int, Result> = emptyMap(),
    val tries: Int = 0, val hint: Boolean = false, val gaveUp: Boolean = false,
    /** What was wrong with the last guess. */
    val note: String? = null,
    /** The line being explained: the best move, or the user's own when it was just as good. */
    val answer: Line? = null, val reasons: List<Reason> = emptyList(), val options: List<Kind> = emptyList(), val picked: Kind? = null,
) {
    val moment: Moment get() = moments[at]
}

/** Grandmaster win chances at the end of the right line and of the line that was played. */
data class Compare(val right: Odds, val played: Odds)
