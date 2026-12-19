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
        updateLanguage(resources.configuration)
        // OSM tile policy: identify the app; keep tiles in the cache dir (no storage permission needed).
        Configuration.getInstance().apply {
            userAgentValue = "PhoneUse/${BuildConfig.VERSION_NAME}"
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
        }
        AppGraph.init(this)
        // The SYSTEM_ALERT_WINDOW fallback of the click-through guide layer (v0.0.80): works even while the
        // accessibility service is off or reconnecting.
        com.phoneuse.overlay.OverlayInk.init(this)
        // v0.0.81: the draggable pill HUD (call and plain task) and the task's real-time screen stream.
        com.phoneuse.overlay.PillHud.init(this)
        com.phoneuse.service.TaskScreenStream.init(this)
        hudScope.launch {
            AppGraph.runner.running.collect { on ->
                if (on) com.phoneuse.service.TaskScreenStream.start(hudScope)
                else com.phoneuse.service.TaskScreenStream.stop()
            }
        }
        // The one-tap routes: the store under the app's own files, read by the buttons and written by a run's finish.
        com.phoneuse.macro.MacroStore.install(filesDir)
        // The model server's TLS + HTTP/2 connection is opened at launch, not while the user waits for a first word.
        com.phoneuse.app.HttpPrewarm.warm(AppGraph.http)
        // Settings "백그라운드 실행": with it on the process is kept up from launch, before any task asks for it.
        appScope.launch {
            val standing = runCatching { AppGraph.settings.backgroundKeepAlive.first() }.getOrDefault(false)
            if (standing) KeepAlive.acquire(this@PhoneUseApp, KeepAlive.SETTING_REASON)
        }
        // The app's own adb client (wireless debugging pairing) needs the app context for its key and port.
        com.phoneuse.virtual.ShellAccess.init(this)
        // A phone that was paired once stays paired: the adb connection is picked up again at launch and kept warm
        // while the app runs (wireless debugging drops idle peers), so the background display works when it is asked.
        appScope.launch { com.phoneuse.virtual.ShellAccess.keepConnected() }
        com.phoneuse.understand.UnderstandScheduler.ensureSweep(this)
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
