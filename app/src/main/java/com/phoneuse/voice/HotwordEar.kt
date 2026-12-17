package com.phoneuse.voice

/**
 * The ear under the wake word (v0.0.73): what the recognizer's own loudness readings say about the room, and what the
 * loop does with that.
 *
 * A `SpeechRecognizer` session ends on its own — it hears nothing, it times out, the engine decides a sentence is over
 * — and the loop opens the next one. The gap between them used to be the same whether the user had just spoken or the
 * pocket had been silent for an hour (see [HotwordCadence]), and that gap is exactly where a phrase goes missing: the
 * owner says "데이지야", the session ends a moment later with nothing to show for it, and the name he says right after
 * lands in a microphone that is not open yet.
 *
 * So the engine's `onRmsChanged` readings are read as a voice detector: a rolling floor of the room's own noise
 * ([floorDb]) and a bar above it ([RISE_DB]). A session that had speech in it is restarted **at once** ([gapFor]),
 * because the person who just spoke is still there and may say the name again; a session that heard nothing keeps the
 * breathing room [HotwordCadence] gives it, so a quiet pocket is not restarted every few hundred milliseconds.
 *
 * Why not an on-device keyword engine (sherpa-onnx, as AURA does): the library is already in this build, but there is
 * no Korean keyword model for it — the published KWS models are English and Chinese (a Korean name would not match
 * their token set), and the smallest Korean streaming recogniser that could read "데이지야" is 378 MB, downloaded before
 * it could listen once. A model that size for a wake word is not a trade this phone should make, so the loop stays on
 * the phone's own recognizer with the ear below on top of it.
 *
 * Pure: levels in, decisions out; no microphone and no Android types, so the rule is checked in a unit test.
 */
class HotwordEar(
    /** How far above the room's own floor a reading must be to count as a voice. */
    val riseDb: Float = RISE_DB,
    /** A reading this high is a voice whatever the floor says: a loud room still has a voice over it. */
    val loudDb: Float = LOUD_DB,
    /** How many sessions in a row may follow speech with no gap at all before one takes a breath. */
    val maxInstant: Int = MAX_INSTANT,
    /** The breath taken after [maxInstant] instant restarts in a row. */
    val restMs: Long = REST_MS,
) {
    /** The room's noise floor, as it stands in this session; NaN until a reading has been taken. */
    var floorDb: Float = Float.NaN
        private set

    /** Levels of this session that were read as a voice. */
    private var voiceReadings = 0

    private var readings = 0

    /** Sessions in a row that were restarted at once (see [gapFor]); survives [reset], which a new session always calls. */
    private var instantStreak = 0

    /** One loudness reading (the recognizer's `onRmsChanged`, roughly -2..10 dB). */
    fun onLevel(db: Float) {
        if (db.isNaN()) return
        readings++
        floorDb = if (floorDb.isNaN()) db else {
            // The floor follows the quiet parts quickly and the loud parts slowly: a voice does not raise it, a room
            // that got louder (a fan, a car) does, in a second or two.
            if (db < floorDb) floorDb + (db - floorDb) * FALL else floorDb + (db - floorDb) * RISE
        }
        if (isVoice(db)) voiceReadings++
    }

    /**
     * The loudness that counts as a voice whatever the floor says (v0.0.75): the fixed [loudDb] is right for a quiet
     * room, but a loud one (a bus, a fan, a TV beside the phone) sits above it, so every reading of the room's own
     * noise was read as a voice — and a session that heard a voice is restarted at once, which is a microphone and a
     * recognizer woken fifty times a minute for nothing. The bar lifts with the measured floor and stays [loudDb] in a
     * quiet room, where [floorDb] is around zero.
     */
    fun loudThreshold(): Float {
        val floor = if (floorDb.isNaN()) DEFAULT_FLOOR else floorDb
        return maxOf(loudDb, floor + LOUD_OVER_FLOOR_DB)
    }

    /** Whether [db] is a voice over the room as it stands. */
    fun isVoice(db: Float): Boolean {
        if (db >= loudThreshold()) return true
        val floor = if (floorDb.isNaN()) DEFAULT_FLOOR else floorDb
        return db >= floor + riseDb
    }

    /** True when this session heard somebody speak (the phrase, or anything else). */
    fun heardVoice(): Boolean = voiceReadings > 0

    /** How many of this session's readings were a voice, for the log and the tests. */
    fun voiceCount(): Int = voiceReadings

    fun readings(): Int = readings

    /** Starts a new session: the floor is kept (the room did not change), what was heard in the last one is not. */
    fun reset() {
        voiceReadings = 0
        readings = 0
    }

    /**
     * The gap before the next session. A session that heard a voice gets none: the person is mid-sentence or about to
     * repeat the name, and a second of silence there is a missed wake. A quiet session gets [quietGapMs] as it always
     * did.
     *
     * No gap at all is right once or twice; a room that keeps sounding like a voice (a TV, a fan, a talk beside the
     * phone) turned it into a loop that reopened the microphone and re-armed the engine back to back, with no rest for
     * the CPU or the recognizer (v0.0.75). After [maxInstant] of them in a row, one session waits [restMs] — short
     * enough that the owner saying the name through it is still heard a moment later.
     */
    fun gapFor(quietGapMs: Long): Long {
        if (!heardVoice()) {
            instantStreak = 0
            return quietGapMs
        }
        if (instantStreak < maxInstant) {
            instantStreak++
            return 0L
        }
        instantStreak = 0
        return restMs
    }

    /** How many instant restarts in a row the loop is on, for the log and the tests. */
    fun instantRestarts(): Int = instantStreak

    companion object {
        /** Above the room's own floor: a voice is a few dB over the noise, a tap or a rustle is not. */
        const val RISE_DB = 6f

        /** A reading this loud is a voice in any room (a shop, a bus, a fan right beside the phone). */
        const val LOUD_DB = 6f

        /** How far above a loud room's floor the fixed [LOUD_DB] is lifted with it (v0.0.75). */
        const val LOUD_OVER_FLOOR_DB = 4f

        /** Instant restarts in a row before one takes [REST_MS]. */
        const val MAX_INSTANT = 3

        /** The breath after them: short enough that the name said just after is still caught. */
        const val REST_MS = 500L

        /** The floor assumed before one has been measured: the middle of the recognizer's range. */
        const val DEFAULT_FLOOR = 0f

        /** How fast the floor follows a quieter room, and how slowly it follows a louder one. */
        const val FALL = 0.35f
        const val RISE = 0.08f
    }
}
