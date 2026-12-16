package com.phoneuse.agent

import com.phoneuse.pc.PcAction
import com.phoneuse.pc.PcClipboard
import com.phoneuse.pc.PcFile
import com.phoneuse.pc.PcFiles
import com.phoneuse.pc.PcHealth
import com.phoneuse.pc.PcJob
import com.phoneuse.pc.PcJobState
import com.phoneuse.pc.PcRemote
import com.phoneuse.pc.PcRemoteException
import com.phoneuse.pc.PcScreen
import com.phoneuse.pc.PcShell
import com.phoneuse.pc.PcWindow
import com.phoneuse.pc.PcWindows
import com.phoneuse.screen.CompressedScreen
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The direct PC tools (v0.0.67): the screen as the picture the model then clicks on, a pixel read off that picture
 * turned back into a fraction, and the argument checks that keep a wrong click off the PC.
 */
class PcControlModuleTest {
    /** The PC agent, answering from a script: no network, no real PC. */
    private class FakePc : PcRemote {
        override val endpoint = "https://quiet-sun.trycloudflare.com"

        /** Every call in the order it came, as "name(argument, …)". */
        val calls = mutableListOf<String>()

        var healthResult = PcHealth("BOOK-87ES0N5KKA", "3.4.4", true, "aside.exe", screenWidth = 1920, screenHeight = 1080)
        var screenResult = PcScreen(byteArrayOf(1, 2, 3, 4), 1280, 720, "hash-1", "turbo", 40_000, 120)
        var actionResult = PcAction("click", 640, 360, 1280, 720, "hash-2", false, byteArrayOf(7, 8))
        var windowsResult = PcWindows(
            listOf(
                PcWindow(131204, "보고서.docx - Word", "WINWORD", false, true),
                PcWindow(5566, "Chrome", "chrome", true, false),
            ),
            count = 2, foreground = 131204, truncated = false,
        )
        var filesResult = PcFiles(
            listOf(PcFile("보고서.docx", "Documents/보고서.docx", false, 24_000, "2026-12-01 10:22")),
            count = 1, scanned = 84, truncated = false,
        )
        var shellResult = PcShell("total 3", "", 0)
        var clipboardResult = PcClipboard("복사해 둔 글", 6, false)
        var failure: PcRemoteException? = null

        private fun <T> answer(value: T): Result<T> = failure?.let { Result.failure(it) } ?: Result.success(value)

        override suspend fun health(): Result<PcHealth> {
            calls += "health"
            return answer(healthResult)
        }

        override suspend fun screenshot(mode: String, since: String): Result<PcScreen> {
            calls += "screen($mode,$since)"
            return answer(screenResult)
        }

        override suspend fun click(x: Double, y: Double, button: String, shot: Boolean): Result<PcAction> {
            calls += "click($x,$y,$button,$shot)"
            return answer(actionResult)
        }

        override suspend fun scroll(dy: Int, x: Double?, y: Double?, shot: Boolean): Result<PcAction> {
            calls += "scroll($dy,$x,$y,$shot)"
            return answer(actionResult)
        }

        override suspend fun drag(fromX: Double, fromY: Double, toX: Double, toY: Double, shot: Boolean): Result<PcAction> {
            calls += "drag($fromX,$fromY,$toX,$toY,$shot)"
            return answer(actionResult)
        }

        override suspend fun typeText(text: String, enter: Boolean, shot: Boolean): Result<PcAction> {
            calls += "type($text,$enter,$shot)"
            return answer(actionResult)
        }

        override suspend fun hotkey(keys: List<String>, shot: Boolean): Result<PcAction> {
            calls += "hotkey(${keys.joinToString("+")},$shot)"
            return answer(actionResult)
        }

        override suspend fun windows(limit: Int): Result<PcWindows> {
            calls += "windows($limit)"
            return answer(windowsResult)
        }

        override suspend fun windowAction(id: Long, action: String, shot: Boolean): Result<PcAction> {
            calls += "window($id,$action,$shot)"
            return answer(actionResult)
        }

        override suspend fun openUrl(url: String, engine: String): Result<PcAction> {
            calls += "url($url,$engine)"
            return answer(actionResult)
        }

        override suspend fun shell(cmd: String, shell: String, timeout: Int): Result<PcShell> {
            calls += "shell($cmd,$shell,$timeout)"
            return answer(shellResult)
        }

        override suspend fun clipboardGet(): Result<PcClipboard> {
            calls += "clipboardRead"
            return answer(clipboardResult)
        }

        override suspend fun clipboardSet(text: String, paste: Boolean): Result<PcAction> {
            calls += "clipboardWrite($text,$paste)"
            return answer(actionResult)
        }

        override suspend fun searchFiles(root: String, query: String, max: Int, depth: Int): Result<PcFiles> {
            calls += "search($root,$query,$max,$depth)"
            return answer(filesResult)
        }

        override suspend fun openFile(root: String, path: String): Result<PcAction> {
            calls += "openFile($root,$path)"
            return answer(actionResult)
        }

        override suspend fun runAside(prompt: String, model: String, permission: String, resumeId: String, effort: String): Result<PcJob> {
            calls += "aside($prompt)"
            return Result.failure(PcRemoteException("not part of these tools"))
        }

        override suspend fun status(jobId: String, offset: Int, limit: Int): Result<PcJobState> =
            Result.failure(PcRemoteException("not part of these tools"))

        override suspend fun stop(jobId: String): Result<String> = Result.failure(PcRemoteException("not part of these tools"))
    }

    private val ctx = object : ToolContext {
        override val screen: CompressedScreen? get() = null
        override suspend fun settled(head: String, afterTool: String?, launched: String?): ToolResult =
            ToolResult(head, null, null, null)
    }

    private fun args(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject

    @Test fun theScreenArrivesAsThePictureTheModelClicksOn() = runTest {
        val pc = FakePc()
        val result = PcControlModule(pc).run("pc_screen", args("""{"mode":"sharp"}"""), ctx)
        assertTrue(result.output, result.output.contains("1280×720"))
        assertTrue(result.output, result.output.contains("picture attached"))
        assertTrue(result.output, result.output.contains("0.5, 0.5"))
        assertEquals(byteArrayOf(1, 2, 3, 4).toList(), result.screenshot!!.toList())
        // The phone's own screen is untouched: a PC picture is not a screen read of this device.
        assertNull(result.screen)
        assertEquals(listOf("screen(sharp,)"), pc.calls)
    }

    @Test fun anUnchangedScreenSendsNoSecondPicture() = runTest {
        val pc = FakePc()
        pc.screenResult = pc.screenResult.copy(jpeg = null)
        val result = PcControlModule(pc).run("pc_screen", args("""{"since":"hash-1"}"""), ctx)
        assertTrue(result.output, result.output.contains("has not changed"))
        assertNull(result.screenshot)
    }

    @Test fun aClickSendsFractionsAndCarriesTheNewScreen() = runTest {
        val pc = FakePc()
        val module = PcControlModule(pc)
        module.run("pc_screen", args("{}"), ctx)
        val result = module.run("pc_click", args("""{"x":0.5,"y":0.25}"""), ctx)
        assertEquals(listOf("screen(turbo,)", "click(0.5,0.25,left,true)"), pc.calls)
        assertTrue(result.output, result.output.contains("clicked left"))
        assertTrue(result.output, result.output.contains("New PC screen 1280×720"))
        assertEquals(byteArrayOf(7, 8).toList(), result.screenshot!!.toList())
    }

    @Test fun aPixelIsReadOffThePictureJustSeen() = runTest {
        val pc = FakePc()
        val module = PcControlModule(pc)
        module.run("pc_screen", args("{}"), ctx)
        module.run("pc_click", args("""{"x":640,"y":360}"""), ctx)
        assertEquals("click(0.5,0.5,left,true)", pc.calls.last())
    }

    @Test fun aPixelBeforeAnyPictureAsksTheMonitor() = runTest {
        val pc = FakePc()
        PcControlModule(pc).run("pc_click", args("""{"x":960,"y":540,"button":"double"}"""), ctx)
        // 960·540 of a 1920×1080 monitor is the centre; the monitor's size is read once, before the click.
        assertEquals(listOf("health", "click(0.5,0.5,double,true)"), pc.calls)
    }

    @Test fun aButtonIsOneOfThreeAndShotCanBeSkipped() = runTest {
        val pc = FakePc()
        val module = PcControlModule(pc)
        module.run("pc_click", args("""{"x":0.1,"y":0.2,"button":"right","shot":false}"""), ctx)
        assertEquals("click(0.1,0.2,right,false)", pc.calls.last())
        val bad = runCatching { module.run("pc_click", args("""{"x":0.1,"y":0.2,"button":"middle"}"""), ctx) }
        assertTrue(bad.exceptionOrNull() is ArgException)
        for (missing in listOf("""{"y":0.2}""", """{"x":0.1}""")) {
            assertTrue(missing, runCatching { module.run("pc_click", args(missing), ctx) }.exceptionOrNull() is ArgException)
        }
    }

    @Test fun aScrollNeedsADirectionAndCanPickTheListFirst() = runTest {
        val pc = FakePc()
        val module = PcControlModule(pc)
        module.run("pc_scroll", args("""{"dy":-3,"x":0.4,"y":0.6}"""), ctx)
        assertEquals("scroll(-3,0.4,0.6,true)", pc.calls.last())
        assertTrue(runCatching { module.run("pc_scroll", args("""{"dy":0}"""), ctx) }.exceptionOrNull() is ArgException)
        assertTrue(runCatching { module.run("pc_scroll", args("""{}"""), ctx) }.exceptionOrNull() is ArgException)
    }

    @Test fun aDragSendsBothEnds() = runTest {
        val pc = FakePc()
        PcControlModule(pc).run("pc_drag", args("""{"from_x":0.2,"from_y":0.3,"to_x":0.8,"to_y":0.7}"""), ctx)
        assertEquals("drag(0.2,0.3,0.8,0.7,true)", pc.calls.last())
    }

    @Test fun typingPastesTheTextAndCanPressEnter() = runTest {
        val pc = FakePc()
        val module = PcControlModule(pc)
        val result = module.run("pc_type", args("""{"text":"보고서","enter":true}"""), ctx)
        assertEquals("type(보고서,true,true)", pc.calls.last())
        assertTrue(result.output, result.output.contains("pressed Enter"))
        assertTrue(runCatching { module.run("pc_type", args("""{"text":""}"""), ctx) }.exceptionOrNull() is ArgException)
    }

    @Test fun aHotkeyTakesOnlyRealKeyNames() = runTest {
        val pc = FakePc()
        val module = PcControlModule(pc)
        module.run("pc_hotkey", args("""{"keys":["ctrl","shift","esc"]}"""), ctx)
        assertEquals("hotkey(ctrl+shift+esc,true)", pc.calls.last())
        for (bad in listOf("""{"keys":[]}""", """{"keys":["page_down"]}""", """{"keys":["ctrl","page down"]}""")) {
            assertTrue(bad, runCatching { module.run("pc_hotkey", args(bad), ctx) }.exceptionOrNull() is ArgException)
        }
        // A blank entry is not a key press of its own: it is dropped, and the real keys still go.
        module.run("pc_hotkey", args("""{"keys":["ctrl",""]}"""), ctx)
        assertEquals("hotkey(ctrl,true)", pc.calls.last())
    }

    @Test fun theWindowListMarksTheActiveWindowAndKeepsTheId() = runTest {
        val pc = FakePc()
        val result = PcControlModule(pc).run("pc_windows", args("""{"limit":40}"""), ctx)
        assertEquals("windows(40)", pc.calls.last())
        assertTrue(result.output, result.output.contains("131204 * · WINWORD · 보고서.docx - Word"))
        assertTrue(result.output, result.output.contains("(minimized)"))
    }

    @Test fun aWindowActionTakesTheListedId() = runTest {
        val pc = FakePc()
        pc.actionResult = PcAction("window", detail = "focus · 보고서.docx - Word")
        val result = PcControlModule(pc).run("pc_window_action", args("""{"id":131204,"action":"focus"}"""), ctx)
        assertEquals("window(131204,focus,true)", pc.calls.last())
        assertTrue(result.output, result.output.contains("보고서.docx - Word"))
        assertTrue(
            runCatching { PcControlModule(pc).run("pc_window_action", args("""{"id":1,"action":"explode"}"""), ctx) }
                .exceptionOrNull() is ArgException,
        )
    }

    @Test fun aUrlOpensInThePcsBrowser() = runTest {
        val pc = FakePc()
        pc.actionResult = PcAction("url", detail = "https://map.naver.com")
        val result = PcControlModule(pc).run("pc_open_url", args("""{"url":"map.naver.com"}"""), ctx)
        assertEquals("url(map.naver.com,naver)", pc.calls.last())
        assertTrue(result.output, result.output.contains("https://map.naver.com"))
    }

    @Test fun aCommandShowsItsOutputAndAFailedExit() = runTest {
        val pc = FakePc()
        pc.shellResult = PcShell("dir output", "액세스가 거부되었습니다", 1)
        val result = PcControlModule(pc).run("pc_shell", args("""{"cmd":"dir","shell":"powershell","timeout":3}"""), ctx)
        assertEquals("shell(dir,powershell,3)", pc.calls.last())
        assertTrue(result.output, result.output.contains("exit 1"))
        assertTrue(result.output, result.output.contains("dir output"))
        assertTrue(result.output, result.output.contains("액세스가 거부되었습니다"))
        assertTrue(result.output, result.output.contains("non-zero exit"))
    }

    @Test fun theClipboardIsReadAndWritten() = runTest {
        val pc = FakePc()
        val module = PcControlModule(pc)
        val read = module.run("pc_clipboard", args("""{"action":"read"}"""), ctx)
        assertTrue(read.output, read.output.contains("복사해 둔 글"))
        module.run("pc_clipboard", args("""{"action":"write","text":"붙여넣을 글","paste":true}"""), ctx)
        assertEquals(listOf("clipboardRead", "clipboardWrite(붙여넣을 글,true)"), pc.calls)
        assertTrue(
            runCatching { module.run("pc_clipboard", args("""{"action":"write"}"""), ctx) }.exceptionOrNull() is ArgException,
        )
    }

    @Test fun aFileSearchListsMatchesAndHowToOpenThem() = runTest {
        val pc = FakePc()
        val result = PcControlModule(pc).run("pc_files_search", args("""{"query":"보고서","root":"documents"}"""), ctx)
        assertEquals("search(documents,보고서,40,4)", pc.calls.last())
        assertTrue(result.output, result.output.contains("보고서.docx"))
        assertTrue(result.output, result.output.contains("Documents/보고서.docx"))
        assertTrue(result.output, result.output.contains("23 KB"))
        assertTrue(result.output, result.output.contains("pc_files_open"))
    }

    @Test fun aSearchWithNoMatchSaysWhatToTryInstead() = runTest {
        val pc = FakePc()
        pc.filesResult = PcFiles(emptyList(), 0, 84, false)
        val result = PcControlModule(pc).run("pc_files_search", args("""{"query":"없는 파일"}"""), ctx)
        assertTrue(result.output, result.output.contains("nothing under 'desktop'"))
        assertTrue(result.output, result.output.contains("another root"))
    }

    @Test fun aFileOpensWithThePathTheSearchGave() = runTest {
        val pc = FakePc()
        pc.actionResult = PcAction("file", detail = "C:\\Users\\me\\Documents\\보고서.docx")
        val result = PcControlModule(pc).run("pc_files_open", args("""{"root":"documents","path":"보고서.docx"}"""), ctx)
        assertEquals("openFile(documents,보고서.docx)", pc.calls.last())
        assertTrue(result.output, result.output.contains("보고서.docx"))
    }

    @Test fun aPcThatCannotBeReachedSaysNothingWasDone() = runTest {
        val pc = FakePc()
        pc.failure = PcRemoteException("PC에 닿지 못했어요: failed to connect", unreachable = true)
        val result = PcControlModule(pc).run("pc_click", args("""{"x":0.5,"y":0.5}"""), ctx)
        assertTrue(result.output, result.output.startsWith("ERROR: nothing was done on the PC"))
        assertTrue(result.output, result.output.contains("pc-agent.py"))
        assertNull(result.screenshot)
    }

    @Test fun anUnknownToolIsRefused() = runTest {
        val result = PcControlModule(FakePc()).run("pc_teleport", args("{}"), ctx)
        assertTrue(result.output.startsWith("ERROR: unknown tool"))
    }
}
