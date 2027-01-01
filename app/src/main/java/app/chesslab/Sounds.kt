package app.chesslab

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import app.chesslab.chess.End
import app.chesslab.chess.Move
import app.chesslab.chess.Position
import kotlin.math.abs

enum class Sound(val res: Int) {
    MOVE(R.raw.move), CAPTURE(R.raw.capture), CASTLE(R.raw.castle), CHECK(R.raw.check), PROMOTE(R.raw.promote), END(R.raw.end), RIGHT(R.raw.right), WRONG(R.raw.wrong);

    companion object {
        /** The sound of [m] played in [p]. */
        fun of(p: Position, m: Move): Sound {
            val n = p.play(m)
            return when {
                n.end != End.NONE -> END
                n.inCheck -> CHECK
                m.promo != 0 -> PROMOTE
                abs(p[m.from]) == 6 && abs(m.to - m.from) == 2 -> CASTLE
                p.isCapture(m) -> CAPTURE
                else -> MOVE
            }
        }
    }
}

class Sounds(context: Context, private val on: () -> Boolean) {
    private val pool = SoundPool.Builder().setMaxStreams(4)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
    private val ids = Sound.entries.associateWith { pool.load(context, it.res, 1) }

    fun play(s: Sound, volume: Float = 1f) {
        if (on()) { val r = pool.play(ids.getValue(s), volume, volume, 1, 0, 1f); android.util.Log.i("chesslab", "sound $s ${if (r == 0) "not ready" else "ok"}") }
    }
}
