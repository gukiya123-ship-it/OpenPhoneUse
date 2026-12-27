package com.phoneuse.agent

import com.phoneuse.app.AppGraph
import com.phoneuse.app.AuthMode
import com.phoneuse.app.ModelProviders
import com.phoneuse.files.DocumentStore
import com.phoneuse.phone.AndroidNotificationSource
import com.phoneuse.phone.NotificationStore
import com.phoneuse.playbook.PlaybookStore
import kotlinx.coroutines.flow.first

/**
 * The agent's tool modules, in the order their tools appear in the model's tool list. That list is part of the
 * prompt and its cache (pinned by ToolSpecsPinTest), so reordering it costs every user a cold cache: add a new
 * module just above the connectors, which change per run anyway (as the assistant model's jev_locate does). A module that needs the phone itself takes
 * [ToolDeps.context], which is null in unit tests, e.g. `d.context?.let { DeviceInfoModule(BatteryProvider.of(it)) }`.
 */
internal object ToolRegistry {
    fun modules(d: ToolDeps): List<ToolModule> {
        val phone = PhoneModule(
            d.phone, d.device, d.confirming, d.runTainted, d.historyTainted,
            asks = d.gate, userAskedCall = d.userAskedCall, userAskedAlarm = d.userAskedAlarm, userAskedTimer = d.userAskedTimer,
        )
        return listOfNotNull(
            d.screen,
            FileModule(d.files, d.confirming),
            UserModule(d.gate),
            MemoryModule(d.memory, d.gate, { d.historyTainted || d.runTainted() }, d.learnLive),
            phone,
            RoutineModule(d.routines),
            // Scheduled tasks (v0.0.74): the phone's alarm runs them; these tools only write them down.
            d.context?.let { ScheduleModule(AppGraph.schedules) },
            // show_card measures a places card from this run's get_location fix.
            ReplyModule { phone.lastLocation },
            MessagingModule(d.messaging, d.gate, d.userFixedSend, d.userAskedDelete),
            PlanModule(),
            ControlsModule(d.phone?.controls),
            PeopleModule(d.phone?.callLog, d.phone?.contactAdder, d.gate, d.userGaveContact),
            // The phone read directly, with no screen and no model call in between: clipboard, app usage, Settings.
            d.context?.let { DeviceExtrasModule(it) },
            // 최근 인증번호: the code from the notification shade, found on the phone. v0.0.97: fill_otp types it straight
            // into the code field on the screen (the digits never enter the conversation).
            d.context?.let {
                OtpModule(OtpQuickAction(AndroidNotificationSource(it, NotificationStore.get(it))), d.device)
            },
            // App guides: a routine the user records once, or a guide the model writes for one app.
            d.context?.let {
                PlaybookModule(
                    PlaybookStore.of(it.filesDir),
                    appLabel = { pkg -> appLabelOf(it, pkg) },
                    version = { pkg -> versionOf(it, pkg) },
                )
            },
            // Web page as text, a web search in one step, the connected server's own model rates, and a short local
            // script: work that is not a tap on the screen.
            d.context?.let {
                WebModule(
                    it,
                    searchKey = { ModelProviders.searchKey(AppGraph.settings.liveApiKey.first()) },
                    serverBase = { AppGraph.settings.compatibleBaseUrl.first() },
                    serverKey = { AppGraph.settings.providerKey(AuthMode.COMPATIBLE).first() },
                )
            },
            // A video on the phone, watched by the model: what happens, its scenes, what is said.
            d.context?.let {
                VideoModule(it, geminiKey = { ModelProviders.searchKey(AppGraph.settings.liveApiKey.first()) })
            },
            // The app's own settings, read and changed from the turn itself ("모델 바꿔", "음성 보정 꺼").
            d.context?.let { SettingsModule(AppGraph.settings) },
            // The app's own background browser (WebView): pages read and driven without the user's screen.
            d.context?.let { BrowserModule(it) },
            // Documents: a .docx/.pdf/text the user gets as a file card in the chat, and reading one back.
            d.context?.let { DocumentModule(DocumentStore(it)) },
            // A second screen the phone drives (an overlay display through the shell user): apps run there while the
            // user keeps their own screen (v0.0.54 restored; the tools were removed in 0.0.50 by mistake).
            d.context?.let { BackgroundModule(it) },
            // The 30 Korean apps this phone knows by heart, and the system intents that skip an app's UI altogether.
            KoreaAppModule(),
            // Pointing at the screen instead of pressing it (v0.0.73): guide marks on the click-through layer, and
            // the mode that turns every press of the run into one.
            GuideModule(d.device),
            SystemShortcutModule { spec -> ShortcutLauncher.open(d.context, { uri -> d.device.openUri(uri) }, spec) },
            // The assistant model, when the user configured one: where an element is (jev_locate).
            d.jev?.let { JevModule(it, d.device) },
            // The user's PC, when Settings › PC 원격제어 is set up: a task run there through Aside.
            d.pc?.let { PcAsideModule(it) },
            // The same PC driven directly (v0.0.67): its screen as a picture, then the click, key, window, file or
            // command that moves the job on, one action and one picture per call.
            d.pc?.let { PcControlModule(it) },
            // Settings › 금고: sign-ins and cards listed by metadata only, filled inside the phone.
            if (d.vault != null && d.context != null) {
                val store = d.vault
                val appContext = d.context
                VaultModule(store, d.device, VaultAsk { site, user -> com.phoneuse.vault.VaultPrompts.ask(appContext, site, user) })
            } else {
                null
            },
            // Pictures and videos made on request (v0.0.96): create_image / create_video. Free Pollinations Sana by
            // default; the Gemini image models, gemini-omni video and APIMaster's paid models run only when chosen
            // in Settings › 그림·영상 만들기. Needs the app context to save into files/generated, so a unit test
            // without one keeps the same tool list as before.
            d.context?.let {
                MediaGenModule(
                    it,
                    http = AppGraph.http,
                    liveKeys = { AppGraph.settings.liveKeys.first() },
                    apiMasterKey = {
                        if (AppGraph.settings.compatibleBaseUrl.first().contains("apimaster.ai", ignoreCase = true)) {
                            AppGraph.settings.providerKey(AuthMode.COMPATIBLE).first()
                        } else {
                            ""
                        }
                    },
                    imageModel = { AppGraph.settings.genImageModel.first() },
                    videoModel = { AppGraph.settings.genVideoModel.first() },
                )
            },
            ConnectorModule(d.connectors, d.confirming),
        )
    }
}
