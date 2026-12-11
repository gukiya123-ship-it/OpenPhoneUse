package com.phoneuse.update

import android.content.Context
import com.phoneuse.BuildConfig
import com.phoneuse.app.AppGraph
import com.phoneuse.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Settings "자동 업데이트" (on by default): when the app comes to the front, it asks GitHub for this fork's newest
 * release and, when there is a newer build, downloads it and opens the system install screen by itself, so the user
 * never has to go into Settings for an update.
 *
 * The rules that keep it from being a nuisance:
 * - one check per app version per session: a version this process already handled (offered, downloading, waiting for
 *   the install permission) is not handled again, and a check that fails is not retried on every resume;
 * - Android installs nothing silently for an ordinary app: the app downloads and opens the system's own "설치"
 *   screen, which is the one tap the user makes;
 * - that screen needs the "install unknown apps" permission once; without it the banner says so, opens the system
 *   permission screen, and goes on by itself once the permission is granted (a resume re-checks it);
 * - nothing is installed whose APK does not carry this app's own package, a higher version and this fork's signature
 *   (see [UpdateInstaller.download]).
 *
 * The state is a [StateFlow] so the app can show a small banner while it works; [start] runs at most once per
 * version, and the settings toggle is read at that moment, so turning it off takes effect on the next start.
 */
object AutoUpdater {

    sealed interface State {
        data object Idle : State

        /** Asking GitHub; nothing is shown (it takes a moment and usually ends with nothing to do). */
        data object Checking : State

        data class Downloading(val release: AppRelease, val done: Long, val total: Long) : State

        /** The system install screen was opened; the user's tap on "설치" finishes it. */
        data class Ready(val release: AppRelease) : State

        /** The APK is downloaded and waits for "install unknown apps" (the banner opens the system screen). */
        data class NeedsPermission(val release: AppRelease) : State

        data class Failed(val message: String) : State
    }

    // Made when the first check runs, not when the class loads: a unit test reads the pure rules without a main looper.
    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Versions this process already handled; [AutoUpdateSession] holds the rule so it can be tested. */
    private val session = AutoUpdateSession()

    private val running = AtomicBoolean(false)

    /** The downloaded APK waiting for the install permission. */
    private var pending: Pair<AppRelease, File>? = null

    /**
     * The start-of-app check. Called when the app comes to the front; it does nothing when the setting is off, this
     * version was already handled in this session, or a run is already going.
     */
    fun start(context: Context, http: OkHttpClient) {
        val app = context.applicationContext
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try {
                val auto = try {
                    AppGraph.settings.autoUpdate.first()
                } catch (e: Exception) {
                    false
                }
                val current = SemVer.parse(BuildConfig.VERSION_NAME) ?: SemVer(0, 0, 0)
                if (!session.begin(auto, BuildConfig.VERSION_NAME)) return@launch
                _state.value = State.Checking
                when (val outcome = UpdateChecker(http, current).check()) {
                    is UpdateChecker.Outcome.Available -> download(app, http, outcome.release)
                    // Nothing to install, or the check failed: stay silent; the next start asks again.
                    else -> _state.value = State.Idle
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = State.Idle
            } finally {
                running.set(false)
            }
        }
    }

    /** The app came back to the front: the install permission may have been granted while it was away. */
    fun onResume(context: Context) {
        val (release, file) = pending ?: return
        if (_state.value !is State.NeedsPermission) return
        if (!UpdateInstaller.canInstall(context)) return
        pending = null
        openInstaller(context.applicationContext, release, file)
    }

    /** The user tapped the banner while the permission was missing: open the system screen that grants it. */
    fun askPermission(context: Context) {
        val app = context.applicationContext
        try {
            context.startActivity(UpdateInstaller.permissionIntent(app))
        } catch (e: Exception) {
            runCatching { context.startActivity(UpdateInstaller.appDetailsIntent(app)) }
        }
    }

    /** The user tapped a finished download: open the install screen again. */
    fun openAgain(context: Context) {
        val (release, file) = pending ?: return
        openInstaller(context.applicationContext, release, file)
    }

    /** Hides a failure line (the next start tries again). */
    fun dismiss() {
        if (_state.value is State.Failed) _state.value = State.Idle
    }

    /** Whether the app should ask GitHub now: on, and this version was not handled yet. */
    fun due(auto: Boolean, version: String, handled: Set<String>): Boolean = auto && version !in handled

    private suspend fun download(context: Context, http: OkHttpClient, release: AppRelease) {
        val declared = release.apk?.size ?: 0L
        _state.value = State.Downloading(release, 0, declared)
        val file = try {
            UpdateInstaller.download(context, http, release) { done, total ->
                _state.value = State.Downloading(release, done, if (total > 0) total else declared)
            }
        } catch (e: CancellationException) {
            _state.value = State.Idle
            throw e
        } catch (e: Exception) {
            _state.value = State.Failed(e.message ?: tr("Couldn't download the update", "업데이트를 내려받지 못했어요"))
            return
        }
        if (!UpdateInstaller.canInstall(context)) {
            // The one permission Android asks for once; the banner opens it and the resume finishes the job.
            pending = release to file
            _state.value = State.NeedsPermission(release)
            return
        }
        openInstaller(context, release, file)
    }

    private fun openInstaller(context: Context, release: AppRelease, file: File) {
        pending = release to file
        _state.value = State.Ready(release)
        if (!UpdateInstaller.openInstaller(context, file)) {
            _state.value = State.Failed(tr("Couldn't open the install screen", "설치 화면을 열지 못했어요"))
        }
    }
}

/**
 * One app session's memory of what it already did about an update: a version handled once (offered, downloading,
 * waiting for the install permission) is not handled again, so a resume or a second start cannot download the same
 * build twice. A changed [reset] is for tests only.
 */
class AutoUpdateSession {
    private val handled = HashSet<String>()

    /** Whether this start should handle [version]: the setting is on and this session has not handled it yet. */
    @Synchronized
    fun begin(auto: Boolean, version: String): Boolean {
        if (!AutoUpdater.due(auto, version, handled)) return false
        handled += version
        return true
    }

    @Synchronized
    fun reset() {
        handled.clear()
    }
}
