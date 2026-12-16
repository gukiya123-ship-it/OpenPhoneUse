package com.phoneuse.agent

import com.phoneuse.pc.PcAction
import com.phoneuse.pc.PcClipboard
import com.phoneuse.pc.PcFiles
import com.phoneuse.pc.PcHealth
import com.phoneuse.pc.PcJob
import com.phoneuse.pc.PcJobState
import com.phoneuse.pc.PcRemote
import com.phoneuse.pc.PcRemoteException
import com.phoneuse.pc.PcScreen
import com.phoneuse.pc.PcShell
import com.phoneuse.pc.PcWindows
import com.phoneuse.screen.CompressedScreen
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One status answer of [FakePc], for a job named job_abc123. */
private fun state(
    name: String,
    running: Boolean = name == "running",
    lines: List<String> = emptyList(),
    next: Int = lines.size,
    session: String = "ses_abc123",
    error: String = "",
) = PcJobState(
    jobId = "job_abc123",
    state = name,
    running = running,
    exitCode = if (running) null else 0,
    sessionId = session,
    elapsed = 12.5,
    lines = lines,
    next = next,
    total = next,
    error = error,
)

/**
 * The pc_aside tools: a finished task's output, a task still running (read on, not waited for), the PC being off,
 * stopping a task, and the arguments the PC agent would refuse anyway.
 */
class PcAsideModuleTest {
    /** The PC agent, answering from a script: no network, no real PC. */
    private class FakePc : PcRemote {
        override val endpoint = "https://quiet-sun.trycloudflare.com"
        var runResult: Result<PcJob> = Result.success(PcJob("job_abc123", "running"))
        var runCalls = mutableListOf<List<String>>()
        var states = ArrayDeque<PcJobState>()
        var statusCalls = mutableListOf<Pair<String, Int>>()
        var stopResult: Result<String> = Result.success("job_abc123")
        var lastStopId = ""

        override suspend fun health(): Result<PcHealth> = Result.success(PcHealth("PC", "3.4.4", true, "aside.exe"))

        // The direct control tools are not what this file tests (see PcControlModuleTest); reaching one here is a bug.
        private fun unused() = Result.failure<PcAction>(PcRemoteException("direct control is not part of pc_aside"))
        override suspend fun screenshot(mode: String, since: String): Result<PcScreen> = Result.failure(PcRemoteException("unused"))
        override suspend fun click(x: Double, y: Double, button: String, shot: Boolean): Result<PcAction> = unused()
        override suspend fun scroll(dy: Int, x: Double?, y: Double?, shot: Boolean): Result<PcAction> = unused()
        override suspend fun drag(fromX: Double, fromY: Double, toX: Double, toY: Double, shot: Boolean): Result<PcAction> = unused()
        override suspend fun typeText(text: String, enter: Boolean, shot: Boolean): Result<PcAction> = unused()
        override suspend fun hotkey(keys: List<String>, shot: Boolean): Result<PcAction> = unused()
        override suspend fun windows(limit: Int): Result<PcWindows> = Result.failure(PcRemoteException("unused"))
        override suspend fun windowAction(id: Long, action: String, shot: Boolean): Result<PcAction> = unused()
        override suspend fun openUrl(url: String, engine: String): Result<PcAction> = unused()
        override suspend fun shell(cmd: String, shell: String, timeout: Int): Result<PcShell> = Result.failure(PcRemoteException("unused"))
        override suspend fun clipboardGet(): Result<PcClipboard> = Result.failure(PcRemoteException("unused"))
        override suspend fun clipboardSet(text: String, paste: Boolean): Result<PcAction> = unused()
        override suspend fun searchFiles(root: String, query: String, max: Int, depth: Int): Result<PcFiles> = Result.failure(PcRemoteException("unused"))
        override suspend fun openFile(root: String, path: String): Result<PcAction> = unused()

        override suspend fun runAside(prompt: String, model: String, permission: String, resumeId: String, effort: String): Result<PcJob> {
            runCalls += listOf(prompt, model, permission, resumeId, effort)
            return runResult
        }

        override suspend fun status(jobId: String, offset: Int, limit: Int): Result<PcJobState> {
            statusCalls += jobId to offset
            return Result.success(states.removeFirstOrNull() ?: state("done", running = false))
        }

        override suspend fun stop(jobId: String): Result<String> {
            lastStopId = jobId
            return stopResult
        }
    }

    private val ctx = object : ToolContext {
        override val screen: CompressedScreen? get() = null
        override suspend fun settled(head: String, afterTool: String?, launched: String?): ToolResult =
            ToolResult(head, null, null, null)
    }

    private fun args(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject

    @Test fun aFinishedTaskReturnsItsOutput() = runTest {
        val pc = FakePc()
        pc.states.addLast(state("done", lines = listOf("opened budget.xlsx", "column D total: 12,300")))
        val result = PcAsideModule(pc).run("pc_aside", args("""{"task":"total column D","wait_seconds":0}"""), ctx)
        assertTrue(result.output, result.output.contains("finished"))
        assertTrue(result.output, result.output.contains("column D total: 12,300"))
        assertTrue(result.output, result.output.contains("ses_abc123"))
        assertEquals(listOf("total column D", "", "guard", "", ""), pc.runCalls.single())
    }

    @Test fun aRunningTaskSaysWhereToReadItOn() = runTest {
        val pc = FakePc()
        pc.states.addLast(state("running", lines = listOf("step 1: opened Explorer"), next = 7))
        val result = PcAsideModule(pc).run("pc_aside", args("""{"task":"clean the desktop","wait_seconds":0}"""), ctx)
        assertTrue(result.output, result.output.contains("still running"))
        assertTrue(result.output, result.output.contains("pc_aside_status"))
        assertTrue(result.output, result.output.contains("offset 7"))
    }

    @Test fun aPcThatCannotBeReachedSaysNothingWasDone() = runTest {
        val pc = FakePc()
        pc.runResult = Result.failure(PcRemoteException("PC에 닿지 못했어요: failed to connect"))
        val result = PcAsideModule(pc).run("pc_aside", args("""{"task":"open Chrome"}"""), ctx)
        assertTrue(result.output, result.output.startsWith("ERROR: nothing was sent to the PC"))
        assertTrue(result.output, result.output.contains("pc-agent.py"))
        assertTrue(pc.statusCalls.isEmpty())
    }

    @Test fun statusReadsTheNewestTaskAndNewLines() = runTest {
        val pc = FakePc()
        pc.states.addLast(state("running", lines = listOf("step 2: renamed folder"), next = 9))
        val result = PcAsideModule(pc).run("pc_aside_status", args("""{"job_id":"job_abc123","offset":8,"wait_seconds":0}"""), ctx)
        assertTrue(result.output, result.output.contains("step 2: renamed folder"))
        assertEquals("job_abc123" to 8, pc.statusCalls.single())
    }

    @Test fun aFailedTaskShowsThePcsOwnError() = runTest {
        val pc = FakePc()
        pc.states.addLast(state("error", running = false, lines = listOf("Access denied"), error = "aside exited with code 1"))
        val result = PcAsideModule(pc).run("pc_aside", args("""{"task":"delete C:\\Windows","wait_seconds":0}"""), ctx)
        assertTrue(result.output, result.output.startsWith("ERROR: PC Aside failed"))
        assertTrue(result.output, result.output.contains("aside exited with code 1"))
        assertTrue(result.output, result.output.contains("Access denied"))
    }

    @Test fun stopEndsTheNewestRunningTask() = runTest {
        val pc = FakePc()
        val result = PcAsideModule(pc).run("pc_aside_stop", args("{}"), ctx)
        assertTrue(result.output, result.output.contains("stopped"))
        assertEquals("", pc.lastStopId)
        pc.stopResult = Result.success("")
        val none = PcAsideModule(pc).run("pc_aside_stop", args("""{"job_id":"job_abc123"}"""), ctx)
        assertTrue(none.output, none.output.contains("nothing was stopped"))
        assertEquals("job_abc123", pc.lastStopId)
    }

    @Test fun permissionAndSessionArePassedAndChecked() = runTest {
        val pc = FakePc()
        pc.states.addLast(state("done", lines = emptyList()))
        PcAsideModule(pc).run(
            "pc_aside",
            args("""{"task":"continue","permission":"full-access","resume":"ses_abc123","model":"muse-ember","effort":"high","wait_seconds":0}"""),
            ctx,
        )
        assertEquals(listOf("continue", "muse-ember", "full-access", "ses_abc123", "high"), pc.runCalls.single())
        for (bad in listOf("""{"task":""}""", """{"task":"x","permission":"root"}""", """{"task":"x","resume":"not-a-session"}""")) {
            val failed = runCatching { PcAsideModule(pc).run("pc_aside", args(bad), ctx) }
            assertTrue(bad, failed.exceptionOrNull() is ArgException)
        }
    }
}
