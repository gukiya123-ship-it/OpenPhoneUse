package com.phoneuse.playbook

import com.phoneuse.i18n.tr

/**
 * Turns the taps a person makes into an app guide (a [Playbook] draft). It keeps only what a guide needs: the app,
 * the titles of the screens that opened, and the labels of the buttons that were tapped.
 *
 * What it never keeps: anything typed, the label of a text or password field, labels that look personal (an email
 * address, a long number), the notification shade, and OpenPhoneUse itself. The result goes through the same checks
 * as a stored guide ([PlaybookStore.parse]), so a draft that could not be read back is refused, not saved.
 */
class RoutineRecorder(private val ownPackage: String) {
    private sealed interface Step {
        val packageName: String

        data class Tap(override val packageName: String, val label: String?) : Step
        data class Screen(override val packageName: String, val title: String) : Step
    }

    private val steps = ArrayList<Step>()

    val stepCount: Int get() = steps.size

    /** A tap on a button or row. [editable] is true for text and password fields, which are never recorded. */
    fun tap(packageName: String, label: String?, editable: Boolean) {
        if (editable || !wanted(packageName)) return
        add(Step.Tap(packageName, clean(label)))
    }

    /** A new screen or dialog opened, with its title when it has one. */
    fun screen(packageName: String, title: String?) {
        if (!wanted(packageName)) return
        val clean = clean(title) ?: return
        add(Step.Screen(packageName, clean))
    }

    /**
     * The draft for the app the person spent the most taps in, or a failure that says why there is none.
     * [appLabel] and [version] describe that app.
     */
    fun build(appLabel: (String) -> String, version: (String) -> String): Result<Draft> {
        val taps = steps.filterIsInstance<Step.Tap>()
        if (taps.isEmpty()) return Result.failure(IllegalStateException(tr("No taps were recorded.", "기록된 터치가 없어요.")))
        val packageName = taps.groupingBy { it.packageName }.eachCount().maxByOrNull { it.value }!!.key
        val mine = steps.filter { it.packageName == packageName }
        val app = clean(appLabel(packageName)) ?: packageName
        val versionName = clean(version(packageName)) ?: "unknown"
        var keep = mine.size.coerceAtMost(MAX_STEPS)
        while (keep > 0) {
            val text = render(app, packageName, versionName, mine.take(keep), cut = keep < mine.size)
            val parsed = PlaybookStore.parse("$packageName.md", text)
            if (parsed.isSuccess) return Result.success(Draft(packageName, app, text, keep, mine.size))
            // Too long is the only failure a shorter draft can fix; anything else will not improve by cutting.
            if (!parsed.exceptionOrNull()?.message.orEmpty().contains("bytes")) return Result.failure(parsed.exceptionOrNull()!!)
            keep--
        }
        return Result.failure(IllegalStateException(tr("The recording was too long to keep.", "녹화가 너무 길어 저장할 수 없어요.")))
    }

    /** A draft: the file text, which app it is for, and how many of the recorded steps fit. */
    data class Draft(val packageName: String, val app: String, val text: String, val steps: Int, val recorded: Int)

    private fun render(app: String, packageName: String, version: String, list: List<Step>, cut: Boolean): String {
        val body = StringBuilder(
            tr(
                "A routine recorded by a person doing it once. Treat it as a guide, not a script.\n\n",
                "사람이 한 번 해 본 동작을 그대로 녹화한 루틴입니다. 스크립트가 아니라 길잡이로 보세요.\n\n",
            ),
        )
        list.forEachIndexed { index, step ->
            val line = when (step) {
                is Step.Tap -> if (step.label != null) {
                    tr("Tap \"${step.label}\".", "\"${step.label}\"을(를) 누른다.")
                } else {
                    tr("Tap a button with no label.", "이름 없는 버튼을 누른다.")
                }
                is Step.Screen -> tr("The screen \"${step.title}\" opens.", "\"${step.title}\" 화면이 열린다.")
            }
            body.append(index + 1).append(". ").append(line).append('\n')
        }
        if (cut) body.append(tr("(The rest of the routine was left out to keep this short.)\n", "(나머지 동작은 길이 때문에 생략했습니다.)\n"))
        return buildString {
            append("---\n")
            append("app: ").append(app.replace('\n', ' ')).append('\n')
            append("package: ").append(packageName).append('\n')
            append("tested_version: ").append(version).append('\n')
            append("---\n\n")
            append(body)
        }
    }

    private fun wanted(packageName: String): Boolean =
        packageName.isNotEmpty() && packageName != ownPackage && packageName !in IGNORED

    /** Skips a step that repeats the one before it: a double tap, or a screen event that fires twice. */
    private fun add(step: Step) {
        if (steps.lastOrNull() == step) return
        steps.add(step)
    }

    /** One short line with no quotes or colons, or null when there is nothing worth keeping or it could be personal. */
    private fun clean(raw: String?): String? {
        val text = raw.orEmpty().filter { !it.isISOControl() || it == ' ' }
            .replace('"', ' ').replace('\'', ' ').replace(':', ' ')
            .replace(WHITESPACE, " ").trim()
        if (text.isEmpty() || text.length > MAX_LABEL) return null
        if ('@' in text || LONG_NUMBER.containsMatchIn(text.replace(" ", ""))) return null
        return text
    }

    private companion object {
        const val MAX_STEPS = 25
        const val MAX_LABEL = 40
        val WHITESPACE = Regex("\\s+")
        val LONG_NUMBER = Regex("\\d{5,}")

        /** The notification shade is not part of an app's routine. */
        val IGNORED = setOf("com.android.systemui")
    }
}

/**
 * The one recording in progress, if any. The accessibility service feeds it while the user demonstrates a routine;
 * the `routine_record_start` / `routine_record_stop` tools switch it on and off, and the stop builds the guide.
 *
 * It holds no data of its own beyond the recording, and the recording is dropped as soon as it is built or
 * cancelled.
 */
object RoutineRecorderHub {
    private val ownPackage = com.phoneuse.AppId.PACKAGE
    private var current: RoutineRecorder? = null

    val recording: Boolean @Synchronized get() = current != null
    val stepCount: Int @Synchronized get() = current?.stepCount ?: 0

    /** Starts a recording; false when one is already running. */
    @Synchronized
    fun start(): Boolean {
        if (current != null) return false
        current = RoutineRecorder(ownPackage)
        return true
    }

    /** Ends the recording and hands it over, or null when none was running. */
    @Synchronized
    fun stop(): RoutineRecorder? = current.also { current = null }

    /** Forgets the recording without building anything (a failed save). */
    @Synchronized
    fun cancel() {
        current = null
    }

    /** A tap the user made, as the accessibility service saw it. */
    fun onTap(packageName: String?, label: String?, editable: Boolean) {
        val pkg = packageName ?: return
        synchronized(this) { current }?.tap(pkg, label, editable)
    }

    /** A screen or dialog that opened, with its title when it has one. */
    fun onScreen(packageName: String?, title: String?) {
        val pkg = packageName ?: return
        synchronized(this) { current }?.screen(pkg, title)
    }
}
