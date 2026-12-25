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
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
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
 * - a build that was offered once stays quiet across restarts: the version and the time are kept on the device, and
 *   the same build is not downloaded and shown again for [OFFER_COOLDOWN_MS] (a restart, a decline or leaving the
 *   install screen does not bring it back); "설정 > 정보 > 업데이트 확인" forgets it at once, on purpose;
 * - a resume asks again, but at most once every [RECHECK_MS]: coming back to the app after the update was published
 *   finds it without a restart, while flicking between apps does not turn into a stream of GitHub calls;
 * - Android installs nothing silently for an ordinary app: the app downloads and opens the system's own "설치"
 *   screen, which is the one tap the user makes;
 * - that screen needs the "install unknown apps" permission once; without it the banner says so, opens the system
 *   permission screen, and goes on by itself once the permission is granted (a resume re-checks it);
 * - nothing is installed whose APK does not carry this app's own package, a higher version and this fork's signature
 *   (see [UpdateInstaller.download]).
 *
 * The state is a [StateFlow] so the app can show a small banner while it works; [start] runs from the app's own
 * resume as well as its launch, at most once per found release and at most once per [RECHECK_MS], and the settings
 * toggle is read at that moment, so turning it off takes effect on the next check.
 */
object AutoUpdater {

    /**
     * v0.0.85 (the owner: "앱 열기만 해도 자동업뎃되게 데이지는 지금 그런 상태잖아"): zero cooldown — every app open /
     * resume asks the channel at once instead of waiting two minutes (v0.0.84). A stale guard only keeps flicking
     * between apps from firing many requests in the same instant.
     */
    const val RECHECK_MS = 0L

    /** v0.0.84: while the app stays open, the update check runs again by itself every 6 hours. */
    const val PERIODIC_MS = 6 * 60 * 60 * 1000L

    /**
     * v0.0.85: zero too — a newer build is offered whenever the app is opened, even if the same build was offered
     * before (a cancelled install screen no longer hides the update for 12 hours).
     */
    const val OFFER_COOLDOWN_MS = 0L

    private const val PREFS = "auto_updates"
    private const val KEY_OFFERED_VERSION = "offered_version"
    private const val KEY_OFFERED_AT = "offered_at"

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
     * The check itself. Called when the app launches and again whenever it comes back to the front; it does nothing
     * when the setting is off, an update is already waiting for the user, the last check was under [RECHECK_MS] ago,
     * or a run is already going.
     */
    fun start(context: Context, http: OkHttpClient) {
        val app = context.applicationContext
        val personalUrl = PersonalUpdates.url()
        val personal = UpdateChannel.personal()
        // An update already downloaded and waiting for the install permission is not replaced by a second check.
        if (pending != null) return
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try {
                val auto = try {
                    AppGraph.settings.autoUpdate.first()
                } catch (e: Exception) {
                    false
                }
                if (!session.begin(auto)) return@launch
                val current = SemVer.parse(BuildConfig.VERSION_NAME) ?: SemVer(0, 0, 0)
                _state.value = State.Checking
                // The owner's own channel first, when this personal build has one and it offers a newer build.
                if (personal && personalUrl.isNotBlank() && checkPersonal(app, http, personalUrl)) return@launch
                // Then the public GitHub release: all builds (personal included) update from it, because the fixed fork
                // signing key and package keep the keys saved in the app's settings (v0.0.84).
                when (val outcome = UpdateChecker(http, current).check()) {
                    is UpdateChecker.Outcome.Available -> {
                        val version = outcome.release.version.toString()
                        val now = System.currentTimeMillis()
                        val prefs = prefs(app)
                        val offered = prefs.getString(KEY_OFFERED_VERSION, null)
                        val offeredAt = prefs.getLong(KEY_OFFERED_AT, 0L)
                        if (!shouldOffer(version, offered, offeredAt, now) || !session.claim(version)) {
                            // Same build, already offered recently: silent across restarts, not downloaded again.
                            _state.value = State.Idle
                        } else {
                            prefs.edit().putString(KEY_OFFERED_VERSION, version).putLong(KEY_OFFERED_AT, now).apply()
                            download(app, http, outcome.release)
                        }
                    }
                    // Nothing to install, or the check failed: stay silent, and let a resume [RECHECK_MS] later ask again.
                    else -> {
                        session.settled()
                        _state.value = State.Idle
                    }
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

    /**
     * While the app stays open (a tablet left on, a long task), asks again every [PERIODIC_MS]. The cooldown and the
     * once-per-version rules of [start] still apply, so this adds a check, never a second download.
     */
    fun startPeriodic(scope: CoroutineScope, context: Context, http: OkHttpClient) {
        val app = context.applicationContext
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(PERIODIC_MS)
                runCatching { start(app, http) }
            }
        }
    }

    /**
     * The personal channel: one GET of a tiny JSON (versionCode/versionName/downloadUrl/sha256), and the same
     * download and install path as a public release. Returns true when it offered something (so the GitHub check is
     * skipped); false when the JSON is missing, unreadable or not newer, and the GitHub release is checked next.
     */
    private suspend fun checkPersonal(context: Context, http: OkHttpClient, url: String): Boolean {
        val body = try {
            withContext(Dispatchers.IO) {
                val request = Request.Builder().url(url).header("User-Agent", UpdateChecker.USER_AGENT).build()
                http.newCall(request).execute().use { response -> if (response.isSuccessful) response.body.string() else null }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val entry = body?.let(PersonalUpdates::parse)
        if (entry == null) {
            session.settled()
            return false
        }
        val installed = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        }.getOrDefault(0L)
        val release = PersonalUpdates.newer(entry, installed)
        if (release == null) {
            session.settled()
            return false
        }
        val now = System.currentTimeMillis()
        val prefs = prefs(context)
        val offered = prefs.getString(KEY_OFFERED_VERSION, null)
        val offeredAt = prefs.getLong(KEY_OFFERED_AT, 0L)
        if (!shouldOffer(entry.versionName, offered, offeredAt, now) || !session.claim(entry.versionName)) {
            _state.value = State.Idle
            return false
        }
        prefs.edit().putString(KEY_OFFERED_VERSION, entry.versionName).putLong(KEY_OFFERED_AT, now).apply()
        download(context, http, release)
        return true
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

    /** Whether the app should ask GitHub now: the setting is on, and the last check is older than [recheckMs]. */
    fun due(auto: Boolean, lastCheckAt: Long, now: Long, recheckMs: Long = RECHECK_MS): Boolean =
        auto && (lastCheckAt <= 0L || now - lastCheckAt >= recheckMs)

    /**
     * Whether [version] may be offered again: never offered on this device, a different version, or
     * [OFFER_COOLDOWN_MS] after the last offer. Restarts read this from the device, so a declined install does not
     * come back every launch.
     */
    fun shouldOffer(version: String, offeredVersion: String?, offeredAt: Long, now: Long): Boolean =
        offeredVersion.isNullOrBlank() || offeredVersion != version.trim() || now - offeredAt >= OFFER_COOLDOWN_MS

    /** A manual "업데이트 확인" forgets the cooldown, so the next check may offer the build again. */
    fun forgetOffer(context: Context) {
        prefs(context.applicationContext).edit().remove(KEY_OFFERED_VERSION).remove(KEY_OFFERED_AT).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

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
 * One app session's memory of what it already did about an update.
 *
 * The clock starts at the last check: a resume may ask GitHub again only after [recheckMs], so a check that found
 * nothing (or failed) is retried without a restart, but only when it is worth a request. A release that was actually
 * offered — downloaded, or waiting for the install permission — is remembered by its version, so no later resume can
 * download the same build twice. Neither is the version installed right now: that said "nothing new" once and then
 * never asked again until the process was killed.
 */
class AutoUpdateSession(private val recheckMs: Long = AutoUpdater.RECHECK_MS) {
    /** Release versions this session offered (or started downloading), so one build is never handled twice. */
    private val handled = HashSet<String>()

    /** When the last check ran, in epoch ms; 0 before the first one. */
    private var lastCheckAt = 0L

    /** Whether a check may run now: the setting is on and the last one is older than the cooldown. */
    @Synchronized
    fun begin(auto: Boolean, at: Long = System.currentTimeMillis()): Boolean {
        if (!AutoUpdater.due(auto, lastCheckAt, at, recheckMs)) return false
        lastCheckAt = at
        return true
    }

    /**
     * The check ended with nothing to install (up to date, no APK, no releases, or a failure): the next one may run
     * after the cooldown.
     */
    @Synchronized
    fun settled(at: Long = System.currentTimeMillis()): Boolean {
        lastCheckAt = at
        return false
    }

    /**
     * The check found [releaseVersion]: true when this is the first time this session offers it (the caller may
     * download and install), false when it was already offered and must be left alone.
     */
    @Synchronized
    fun claim(releaseVersion: String, at: Long = System.currentTimeMillis()): Boolean {
        lastCheckAt = at
        return handled.add(releaseVersion.trim())
    }

    /** The release versions already offered in this session. */
    @Synchronized
    fun handledVersions(): Set<String> = handled.toSet()

    @Synchronized
    fun reset() {
        handled.clear()
        lastCheckAt = 0L
    }
}
