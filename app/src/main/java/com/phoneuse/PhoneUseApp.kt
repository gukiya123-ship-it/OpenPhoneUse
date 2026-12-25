package com.phoneuse

import android.app.Application
import com.phoneuse.app.AppGraph
import com.phoneuse.i18n.Lang
import com.phoneuse.service.KeepAlive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import java.io.File

class PhoneUseApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val hudScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        // v0.0.92: the crash recorder goes in before anything else, and a crash recorded at the previous start
        // turns on SAFE MODE (preview toggle off, background display not auto-restored at launch) before any of
        // those persisted states are read. Keys, conversations and memories are never touched.
        runCatching { com.phoneuse.app.CrashGuard.install(this) }
        runCatching { com.phoneuse.app.CrashGuard.recoverIfNeeded(this) }
        runCatching { updateLanguage(resources.configuration) }
        // OSM tile policy: identify the app; keep tiles in the cache dir (no storage permission needed).
        runCatching {
            Configuration.getInstance().apply {
                userAgentValue = "PhoneUse/${BuildConfig.VERSION_NAME}"
                osmdroidBasePath = File(cacheDir, "osmdroid")
                osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
            }
        }
        runCatching { AppGraph.init(this) }
        // The SYSTEM_ALERT_WINDOW fallback of the click-through guide layer (v0.0.80): works even while the
        // accessibility service is off or reconnecting.
        runCatching { com.phoneuse.overlay.OverlayInk.init(this) }
        // v0.0.81: the draggable pill HUD (call and plain task) and the task's real-time screen stream.
        runCatching { com.phoneuse.overlay.PillHud.init(this) }
        // v0.0.85: the background screen PIP as a system overlay (stays above any app) and its visibility rule.
        // v0.0.92: each launch hook is guarded on its own — one failing piece of the preview must not stop the app
        // from opening (the v0.0.91 start crash went lost with no stack; now it is recorded and isolated).
        runCatching { com.phoneuse.overlay.SystemPip.init(this) }
        runCatching { com.phoneuse.overlay.SystemPip.start(this) }
        runCatching { com.phoneuse.service.TaskScreenStream.init(this) }
        hudScope.launch {
            AppGraph.runner.running.collect { on ->
                if (on) com.phoneuse.service.TaskScreenStream.start(hudScope)
                else com.phoneuse.service.TaskScreenStream.stop()
            }
        }
        // The one-tap routes: the store under the app's own files, read by the buttons and written by a run's finish.
        runCatching { com.phoneuse.macro.MacroStore.install(filesDir) }
        // The model server's TLS + HTTP/2 connection is opened at launch, not while the user waits for a first word.
        runCatching { com.phoneuse.app.HttpPrewarm.warm(AppGraph.http) }
        // v0.0.84 ("모두 다 내가 까는 앱들은 자동업뎃 기본이야"): the update check runs again by itself every 6 hours
        // while the app stays open; a resume check (MainActivity.onResume) and the manual "업데이트 확인" also run it.
        com.phoneuse.update.AutoUpdater.startPeriodic(appScope, this, AppGraph.http)
        // Settings "백그라운드 실행": with it on the process is kept up from launch, before any task asks for it.
        appScope.launch {
            val standing = runCatching { AppGraph.settings.backgroundKeepAlive.first() }.getOrDefault(false)
            if (standing) KeepAlive.acquire(this@PhoneUseApp, KeepAlive.SETTING_REASON)
        }
        // The app's own adb client (wireless debugging pairing) needs the app context for its key and port.
        runCatching { com.phoneuse.virtual.ShellAccess.init(this) }
        // v0.0.84: the background display's live feed (overlay route) and its state at launch.
        runCatching { com.phoneuse.virtual.BackgroundFrameFeed.init(this) }
        runCatching { com.phoneuse.virtual.BackgroundDisplay.initState(this) }
        hudScope.launch {
            kotlinx.coroutines.flow.combine(
                com.phoneuse.virtual.BackgroundDisplay.active,
                com.phoneuse.virtual.BackgroundDisplay.routeFlow,
            ) { on, route -> on && route == com.phoneuse.virtual.BackgroundDisplay.Route.OVERLAY_DISPLAY }
                .collect { on -> if (on) com.phoneuse.virtual.BackgroundFrameFeed.start(appScope) else com.phoneuse.virtual.BackgroundFrameFeed.stop() }
        }
        // A phone that was paired once stays paired: the adb connection is picked up again at launch and kept warm
        // while the app runs (wireless debugging drops idle peers), so the background display works when it is asked.
        appScope.launch {
            com.phoneuse.virtual.ShellAccess.keepConnected()
        }
        appScope.launch {
            // Background display left on: bring it back (a Shizuku background screen ends with the previous process).
            runCatching { com.phoneuse.virtual.BackgroundDisplay.syncIfNeeded(this@PhoneUseApp) }
                .onFailure { android.util.Log.w("PhoneUse", "background display sync skipped", it) }
        }
        runCatching { com.phoneuse.understand.UnderstandScheduler.ensureSweep(this) }
        // The built-in guides for the 30 Korean apps, once per install: the first task in each starts from a guide.
        appScope.launch {
            runCatching {
                com.phoneuse.playbook.KoreaAppPlaybooks.seed(com.phoneuse.playbook.PlaybookStore.of(filesDir), filesDir)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        updateLanguage(newConfig)
    }

    /** v0.0.85: the OOM guard of the parallel web sessions (mini-aside's onTrimMemory rule): under memory pressure
     * the oldest finished background sessions are released first; nothing running is touched. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        runCatching { AppGraph.parallelWeb.onTrimMemory(level) }
    }

    /** A per-app language (Android 13+) wins: a configuration change can carry the system's languages instead. */
    private fun updateLanguage(config: android.content.res.Configuration) {
        val perApp = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            getSystemService(android.app.LocaleManager::class.java).applicationLocales
        } else {
            android.os.LocaleList.getEmptyLocaleList()
        }
        Lang.update(if (perApp.isEmpty) config.locales else perApp)
        com.phoneuse.i18n.Region.update(android.content.res.Resources.getSystem().configuration.locales)
    }
}
