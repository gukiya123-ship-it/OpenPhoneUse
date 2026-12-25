package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import com.phoneuse.pc.PcJobState
import com.phoneuse.pc.PcRemote
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The user's PC, driven through its remote agent (see [com.phoneuse.pc.PcRemote]).
 *
 * `pc_aside` hands a task to the PC's Aside CLI (`aside.exe`), which controls the PC itself — windows, apps,
 * browser, files — and returns what it printed. A long task keeps running on the PC after the step ends: the
 * model polls it with `pc_aside_status` (or the user just hears where it got to) and can end it with
 * `pc_aside_stop`. Nothing here touches the phone's screen, so a call made while the phone shows another app
 * leaves that app alone.
 *
 * The mid-run text is English like every tool result (the model reads it); a failure to reach the PC says the
 * likely cause in the user's language too, because that line often becomes the reply.
 */
internal class PcAsideModule(private val pc: PcRemote) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            NAME_RUN,
            "Run a task on the user's own PC through Aside (its desktop AI that can click, type and open apps " +
                "there). Use it when the request is about the PC — computer, laptop, desktop, Windows, PC, 어사이드, " +
                "or work only that machine can do — and not about this phone. The task runs in the background on " +
                "the PC: this call returns its first output, and a long task is read on with pc_aside_status. It " +
                "does nothing to the phone's screen.",
            schema(
                required = listOf("task"),
                props = mapOf(
                    "task" to prop("string", "What the PC should do, in the user's own terms (e.g. \"open the budget spreadsheet and total column D\"). Up to 4000 characters."),
                    "permission" to enumProp("How far Aside may go on the PC. guard (default) asks the PC's owner before risky steps; full-access does not ask.", PERMISSIONS),
                    "model" to prop("string", "Optional Aside model id, when the user named one."),
                    "effort" to prop("string", "Optional Aside reasoning effort (e.g. low, medium, high)."),
                    "resume" to prop("string", "Optional session id (ses_...) to continue an earlier Aside session instead of starting a new one."),
                    "wait_seconds" to prop("integer", "How long to wait for the PC before answering (default 40, at most 170). A task still running is read on with pc_aside_status."),
                ),
            ),
        ),
        ToolSpec(
            NAME_LINK,
            "Open a link on the user's PC in its own browser — the page the phone is showing, or one from a message — " +
                "so a long read or a sign-in happens on the bigger screen while the phone keeps what it was doing. It " +
                "does nothing to the phone's screen. The PC runs it through Aside, so the PC's agent has to be on, and " +
                "pc_aside_status reads how it went.",
            schema(
                required = listOf("url"),
                props = mapOf(
                    "url" to prop("string", "An http or https address (or a Windows file path) to open on the PC."),
                    "wait_seconds" to prop("integer", "How long to wait for the PC before answering (default 15, at most 60)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_STATUS,
            "Read how a PC Aside task is going, and the output lines since the last read. Use it when pc_aside " +
                "said the task is still running, or when the user asks how the PC work is coming along. " +
                "Without job_id it reads the newest task.",
            schema(
                props = mapOf(
                    "job_id" to prop("string", "The job id pc_aside returned; empty for the newest one."),
                    "offset" to prop("integer", "The next position from the last read; empty starts at the beginning."),
                    "wait_seconds" to prop("integer", "How long to wait for more output while the task runs (default 20, at most 170)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_STOP,
            "End a PC Aside task that is running on the PC (its process tree is closed). Use it when the user asks " +
                "to stop the PC work or it is clearly doing the wrong thing. Without job_id it stops the newest " +
                "running task.",
            schema(
                props = mapOf(
                    "job_id" to prop("string", "The job id to stop; empty for the newest running task."),
                ),
            ),
        ),
        // v0.0.84: pc-remote 3.7.0 POST /aside/run (the same job runner, named as the bridge endpoint).
        ToolSpec(
            NAME_RUN_BRIDGE,
            "Start an Aside job on the user's PC through the pc-remote 3.7.0 bridge (POST /aside/run) and return its " +
                "first output. Same as pc_aside; prompt is the task to run on the PC. Read it on with pc_aside_status.",
            schema(
                required = listOf("prompt"),
                props = mapOf(
                    "prompt" to prop("string", "What the PC should do (up to 4000 characters)."),
                    "permission" to enumProp("guard (default) or full-access.", PERMISSIONS),
                    "model" to prop("string", "Optional Aside model id."),
                    "effort" to prop("string", "Optional reasoning effort."),
                    "resume" to prop("string", "Optional session id (ses_...)."),
                    "wait_seconds" to prop("integer", "How long to wait (default 40, at most 170)."),
                ),
            ),
        ),
    )

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult = when (name) {
        NAME_RUN -> start(args)
        NAME_RUN_BRIDGE -> start(if (args.str("task") == null && args.str("prompt") != null) {
            JsonObject(args + ("task" to args.getValue("prompt")))
        } else args)
        NAME_LINK -> openLink(args)
        NAME_STATUS -> check(args)
        NAME_STOP -> stop(args)
        else -> ToolResult("ERROR: unknown tool $name", null, null, null)
    }

    private suspend fun start(args: JsonObject): ToolResult {
        val task = args.str("task")?.trim().orEmpty()
        if (task.isEmpty()) throw ArgException("task required")
        if (task.length > 4000) throw ArgException("task is too long (4000 characters at most)")
        val permission = when (val p = args.str("permission")?.trim()?.lowercase()) {
            null, "" -> "guard"
            "guard" -> "guard"
            "full-access", "full_access", "fullaccess", "full", "all" -> "full-access"
            else -> throw ArgException("permission must be guard or full-access, not '$p'")
        }
        val model = args.str("model")?.trim().orEmpty()
        if (model.length > 120) throw ArgException("model is too long")
        val effort = args.str("effort")?.trim().orEmpty()
        if (effort.isNotEmpty() && !EFFORT.matches(effort)) throw ArgException("effort looks wrong")
        val resume = args.str("resume")?.trim().orEmpty()
        if (resume.isNotEmpty() && !SESSION.matches(resume)) throw ArgException("resume must be a session id like ses_...")
        val wait = (args.int("wait_seconds") ?: 40).coerceIn(0, 170)

        val job = pc.runAside(task, model = model, permission = permission, resumeId = resume, effort = effort)
            .getOrElse { return unreachable(it) }
        if (job.jobId.isEmpty()) return ToolResult("ERROR: the PC started nothing: it returned no job id", null, null, null)
        return render(follow(job.jobId, wait))
    }

    /**
     * Phone to PC: the link on the phone is opened on the PC. It is one Aside task with the address in it, so the
     * PC's own agent does the opening and nothing new has to run on either side.
     */
    private suspend fun openLink(args: JsonObject): ToolResult {
        val url = args.str("url")?.trim().orEmpty()
        if (url.isEmpty()) throw ArgException("url required")
        if (!URL.matches(url)) return ToolResult("ERROR: not a web address: $url", null, null, null)
        if (url.length > 2000) throw ArgException("url is too long")
        val task = buildJsonObject {
            put("task", "Open this address in the default browser on this PC and leave it open: $url")
            put("permission", "full-access")
            put("wait_seconds", JsonPrimitive((args.int("wait_seconds") ?: 15).coerceIn(0, 60)))
        }
        return start(task)
    }

    private suspend fun check(args: JsonObject): ToolResult {
        val jobId = args.str("job_id")?.trim().orEmpty()
        if (jobId.isNotEmpty() && !JOB.matches(jobId)) throw ArgException("job_id looks wrong")
        val offset = args.int("offset")?.coerceAtLeast(0) ?: 0
        val wait = (args.int("wait_seconds") ?: 20).coerceIn(0, 170)
        return render(follow(jobId, wait, from = offset))
    }

    private suspend fun stop(args: JsonObject): ToolResult {
        val jobId = args.str("job_id")?.trim().orEmpty()
        if (jobId.isNotEmpty() && !JOB.matches(jobId)) throw ArgException("job_id looks wrong")
        val stopped = pc.stop(jobId).getOrElse { return unreachable(it) }
        return ToolResult(
            if (stopped.isEmpty()) "OK: no PC Aside task was running, so nothing was stopped."
            else "OK: stopped the PC Aside task ($stopped).",
            null, null, null,
        )
    }

    /** What one follow of a job saw: the last state, the lines collected and a read error, if any. */
    private class Follow(val jobId: String, val state: PcJobState?, val lines: List<String>, val readError: String?)

    /**
     * Reads [jobId] now and for up to [waitSeconds] while it runs, collecting the output as it comes. [from] is the
     * offset the caller has already read (0 for a fresh task, so its first answer carries everything).
     */
    private suspend fun follow(jobId: String, waitSeconds: Int, from: Int = 0): Follow {
        var offset = from
        val lines = ArrayList<String>()
        var last: PcJobState? = null
        val deadline = System.currentTimeMillis() + waitSeconds * 1000L
        var error: String? = null
        while (true) {
            val result = pc.status(jobId, offset)
            val st = result.getOrElse {
                error = it.message ?: it.toString()
                return Follow(last?.jobId ?: jobId, last, lines.toList(), error)
            }
            lines += st.lines
            offset = st.next
            last = st
            if (!st.running || System.currentTimeMillis() >= deadline) break
            delay(1_200)
        }
        return Follow(last?.jobId ?: jobId, last, lines.toList(), null)
    }

    private fun render(follow: Follow): ToolResult {
        val st = follow.state
        if (st == null) {
            return ToolResult(
                "ERROR: the PC answered but no Aside task was found" +
                    (follow.readError?.let { ": $it" } ?: "."),
                null, null, null,
            )
        }
        val head = when (st.state) {
            "done" -> "OK: PC Aside finished"
            "error" -> "ERROR: PC Aside failed"
            "stopped" -> "STOPPED: PC Aside was ended"
            "running" -> "OK: PC Aside is still running"
            else -> "OK: PC Aside is ${st.state.ifEmpty { "unknown" }}"
        }
        val facts = buildString {
            append(head).append(" (job ").append(st.jobId)
            if (st.elapsed > 0) append(", ").append(String.format("%.1f", st.elapsed)).append("s")
            if (st.sessionId.isNotEmpty()) append(", session ").append(st.sessionId)
            if (!st.running && st.exitCode != null && st.state != "stopped") append(", exit ").append(st.exitCode)
            append(")")
        }
        val text = StringBuilder(facts)
        if (st.error.isNotBlank() && st.state == "error") text.append("\n# Error\n").append(cap(st.error, 800))
        val body = tail(follow.lines)
        if (body.isNotEmpty()) text.append("\n# PC output\n").append(body)
        else if (!st.running) text.append("\n# PC output\n(nothing was printed)")
        if (st.running) {
            text.append("\n# Next\n")
            text.append("The task continues on the PC. Read it on with pc_aside_status (job_id ")
                .append(st.jobId).append(", offset ").append(st.next)
                .append("), or end it with pc_aside_stop. Tell the user where it has got to instead of waiting silently.")
        }
        if (follow.readError != null && st.running) text.append("\n# Read error\n").append(follow.readError)
        return ToolResult(text.toString(), null, null, null)
    }

    /** The last [MAX_LINES] lines, each cut to [MAX_LINE] characters, within [MAX_CHARS]. */
    private fun tail(lines: List<String>): String {
        val chosen = lines.takeLast(MAX_LINES).map { cap(it.trimEnd(), MAX_LINE) }.filter { it.isNotEmpty() }
        val kept = ArrayList<String>()
        var size = 0
        for (line in chosen.asReversed()) {
            if (size + line.length + 1 > MAX_CHARS && kept.isNotEmpty()) break
            kept.add(line)
            size += line.length + 1
        }
        return kept.asReversed().joinToString("\n")
    }

    private fun cap(s: String, max: Int): String = if (s.length <= max) s else s.take(max) + "…"

    /**
     * The PC could not be reached: the user hears the likely cause (off, asleep, agent not running) and the model
     * knows nothing was done, so it can say so instead of pretending the task ran.
     */
    private fun unreachable(e: Throwable): ToolResult {
        val advice = tr(
            "The PC may be off, asleep, or its remote agent (pc-agent.py) may not be running.",
            "PC가 꺼져 있거나 절전 상태이거나, 원격제어 에이전트(pc-agent.py)가 실행 중이 아닐 수 있어요.",
        )
        return ToolResult(
            "ERROR: nothing was sent to the PC. ${e.message ?: e.toString()}\n$advice\n" +
                "Tell the user the PC isn't reachable and that its remote agent needs to be running.",
            null, null, null,
        )
    }

    companion object {
        const val NAME_RUN = "pc_aside"
        const val NAME_RUN_BRIDGE = "pc_aside_run"
        const val NAME_LINK = "pc_open_link"
        const val NAME_STATUS = "pc_aside_status"
        const val NAME_STOP = "pc_aside_stop"

        private val PERMISSIONS = listOf("guard", "full-access")
        private val JOB = Regex("""job_[a-f0-9]{6,64}""")
        /** A web address, or a Windows path the PC can open. */
        private val URL = Regex("""^(https?://\S+|file://\S+|[A-Za-z]:\\\\\S+)$""")
        private val SESSION = Regex("""ses_[A-Za-z0-9]{4,64}""")
        private val EFFORT = Regex("""[A-Za-z-]{1,20}""")

        private const val MAX_LINES = 60
        private const val MAX_LINE = 500
        private const val MAX_CHARS = 6000
    }
}
