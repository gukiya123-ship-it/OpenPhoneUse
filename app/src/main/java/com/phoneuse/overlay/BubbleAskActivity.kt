package com.phoneuse.overlay

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import com.phoneuse.app.AppGraph
import com.phoneuse.app.FontSize
import com.phoneuse.app.Source
import com.phoneuse.app.ThemeMode
import com.phoneuse.ui.MainActivity
import com.phoneuse.ui.theme.PhoneUseTheme
import com.phoneuse.ui.theme.isDark
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * The floating button's order sheet, in a window of the app's own.
 *
 * The button used to open its panel as an overlay window added by the accessibility service. That window can take
 * focus and show a keyboard, but it is not an app window, and typing in it did not behave like typing anywhere
 * else: the field and the keyboard fought over focus, and a Korean syllable being composed could be cut in the
 * middle. An activity starts with nothing to fight over — the keyboard, the IME's composition, the cursor and the
 * scrim over the app behind are the platform's own — so the order box behaves exactly like the chat's.
 *
 * The app in front stays behind the dim, and the task starts in it: [send] starts the run while this window is
 * still up, which is what "the app in front" means to the agent, and the sheet closes before the agent reads a
 * screen (its first read comes after the first model call).
 */
class BubbleAskActivity : ComponentActivity() {

    private var done = false

    /** Counts the requests to listen: the button's long press, whether it opened the sheet or found it up. */
    private val voiceRequests = MutableStateFlow(0)

    /** Held rather than tapped on the way in: what is said is sent by itself when the words end. */
    private var autoSend = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Said as the wake word with the screen off: light it so the sheet is there, as the chat does. And it is drawn
        // over the lock screen (v0.0.62): the phrase is meant to start a conversation the moment it is spoken, so the
        // sheet, its field and its microphone are usable before the phone is unlocked, exactly like the chat behind it.
        setTurnScreenOn(true)
        setShowWhenLocked(true)
        if (instance != null && instance !== this) finish()
        instance = this
        // Opened by holding the button: listen straight away, without waiting for a tap in the field.
        autoSend = intent.getBooleanExtra(EXTRA_AUTO_SEND, false)
        // The app behind the sheet, kept from the accessibility events: its chips are ready with the sheet.
        val foreground = intent.getStringExtra(EXTRA_PACKAGE) ?: ForegroundApp.recent()
        if (intent.getBooleanExtra(EXTRA_VOICE, false)) voiceRequests.value = 1
        setContent {
            // Settings "백그라운드 실행": the order sheet is a screen of the app's own, so the display never sleeps
            // while it is up either.
            val keepAwake by AppGraph.settings.backgroundKeepAlive.collectAsState(false)
            LaunchedEffect(keepAwake) {
                if (keepAwake) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            val theme by AppGraph.themeMode.collectAsState()
            val fontSize by AppGraph.fontSize.collectAsState()
            val voice by voiceRequests.collectAsState()
            PhoneUseTheme(isDark(theme ?: ThemeMode.SYSTEM), (fontSize ?: FontSize.DEFAULT).scale) {
                BubbleSheet(
                    onSend = ::send,
                    onPause = { AppGraph.runner.pause() },
                    onResume = { AppGraph.runner.resume() },
                    onStop = { AppGraph.runner.stop() },
                    onCall = { startOrShowCall() },
                    onClose = { finish() },
                    onHideButton = ::hideButton,
                    voiceSignal = voice,
                    autoSend = autoSend,
                    foreground = foreground,
                )
            }
        }
    }

    /** The sheet's 통화 chip: a live call brings its own screen back, and without one a call starts here. */
    private fun startOrShowCall() {
        if (com.phoneuse.voice.CallSession.state.value.active) {
            startActivity(
                android.content.Intent(this, MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
            return
        }
        if (!com.phoneuse.voice.CallService.launch(this)) {
            startActivity(
                android.content.Intent(this, MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        }
    }

    /** The button was held while this sheet is up: listen where the sheet already is. */
    private fun listen() {
        voiceRequests.value += 1
    }

    /**
     * The sheet's "버튼 끄기": the floating button goes away for good (Settings › 플로팅 버튼 turns it back on), and
     * the sheet with it. Turning off the button from its own sheet is where someone who has had enough of it looks.
     */
    private fun hideButton() {
        lifecycleScope.launch { AppGraph.settings.setFloatingButton(false) }
        finish()
    }

    override fun onStart() {
        super.onStart()
        AppGraph.screenStarted()
    }

    override fun onStop() {
        AppGraph.screenStopped()
        super.onStop()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /**
     * Sends the sheet's text: it starts a task in the app in front when nothing runs, steers a running one, and
     * carries on a paused one. False when nothing took it (the sheet keeps the text and says so).
     */
    private fun send(text: String): Boolean {
        if (done) return false
        val runner = AppGraph.runner
        val typed = text.trim()
        val taken = when (BubbleLogic.command(runner.running.value, runner.paused.value, typed)) {
            BubbleCommand.NONE -> false
            BubbleCommand.START -> runner.send(null, typed, Source.APP)
            BubbleCommand.STEER -> runner.steerOrSend(typed)
            // The run may have just ended: then the words carry on as its next message, as in the chat composer.
            BubbleCommand.STEER_AND_RESUME -> runner.steerOrSend(typed).also { if (it) runner.resume() }
        }
        if (taken) {
            done = true
            finish()
        }
        return taken
    }

    companion object {
        /** The sheet that is up, if any: a run starting elsewhere puts it away (it would cover the run). */
        @Volatile
        private var instance: BubbleAskActivity? = null

        fun isOpen(): Boolean = instance != null

        /** Listening asked for from outside (the floating button's long press): the open sheet starts it. */
        fun startVoice() {
            instance?.listen()
        }

        /** The sheet opens listening when the button that opened it was held instead of tapped. */
        const val EXTRA_VOICE = "voice"

        /** …and sends what was said by itself when the words end, without a second tap. */
        const val EXTRA_AUTO_SEND = "auto_send"

        /** The package of the app that was in front when the sheet opened (its chips depend on it). */
        const val EXTRA_PACKAGE = "foreground_package"

        fun closeIfOpen() {
            instance?.finish()
        }
    }
}
