package com.phoneuse.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.phoneuse.agent.MediaGenModule
import com.phoneuse.agent.ToolContext
import com.phoneuse.agent.ToolResult
import com.phoneuse.cards.CardJson
import com.phoneuse.cards.CardParse
import com.phoneuse.cards.MediaCard
import com.phoneuse.media.ImageModels
import com.phoneuse.media.MediaGenerator
import com.phoneuse.media.VideoModels
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.security.SecretBox
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.96 — pictures and videos on request:
 *
 * 1. `create_image` / `create_video` (agent/MediaGenModule.kt, media/MediaGen.kt, media/MediaGenerator.kt) with the
 *    free Pollinations Sana image model by default and Gemini / APIMaster behind a Settings choice;
 * 2. a MediaCard drawn in the chat (cards/CardSpec.kt, ui/cards/MediaCardView.kt) with the large view, 갤러리 저장
 *    and 공유, the file kept in files/generated (files/GeneratedMedia.kt);
 * 3. Settings › 그림·영상 만들기 (SettingsStore `gen_image_model` / `gen_video_model`, SettingsScreen choices and
 *    the measured status dialog), defaulting to the free image model and the honest "auto" video model;
 * 4. the version and changelog.
 */
class V096IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    // ---------------------------------------------------------------- 1. the tools and the providers

    @Test fun theImageAndVideoToolsExistAndAreWired() {
        val module = main("agent/MediaGenModule.kt")
        assertTrue(module.contains("internal class MediaGenModule("))
        assertTrue(module.contains("\"create_image\""))
        assertTrue(module.contains("\"create_video\""))
        assertTrue(module.contains("imageModel: suspend () -> String = { ImageModels.FREE }"))
        assertTrue(module.contains("videoModel: suspend () -> String = { VideoModels.AUTO }"))
        assertTrue(module.contains("card = card"))
        assertTrue(module.contains("MediaCard("))
        val registry = main("agent/ToolRegistry.kt")
        assertTrue(registry.contains("MediaGenModule("))
        assertTrue(registry.contains("AppGraph.settings.genImageModel.first()"))
        assertTrue(registry.contains("AppGraph.settings.genVideoModel.first()"))
        assertTrue(registry.contains("AppGraph.settings.liveKeys.first()"))
        assertTrue(registry.contains("apimaster.ai"))
        val prompt = main("agent/AgentPrompt.kt")
        assertTrue(prompt.contains("create_image"))
        assertTrue(prompt.contains("create_video"))
    }

    @Test fun theGeneratorSpeaksAllThreeProvidersAndKeepsKeysInTheHeader() {
        val gen = main("media/MediaGenerator.kt")
        assertTrue(gen.contains("class MediaGenerator("))
        assertTrue(gen.contains("GenOutcome.Ok("))
        assertTrue(gen.contains("GenOutcome.Failed("))
        assertTrue(gen.contains("mapOf(\"x-goog-api-key\" to key)"))
        assertTrue(gen.contains("mapOf(\"Authorization\" to \"Bearer \$key\")"))
        assertTrue(gen.contains("\"/images/generations\""))
        assertTrue(gen.contains("\"/videos/generations\""))
        assertTrue(gen.contains("pollinationsBase"))
        assertTrue(gen.contains("MediaGen.pollinationsUrl("))
        assertTrue(gen.contains("MediaGen.geminiImageBody("))
        assertTrue(gen.contains("MediaGen.apiMasterVideoBody("))

        val media = main("media/MediaGen.kt")
        assertTrue(media.contains("const val GEMINI_BASE = \"https://generativelanguage.googleapis.com/v1beta/models/\""))
        assertTrue(media.contains("const val POLLINATIONS_BASE = \"https://image.pollinations.ai/prompt/\""))
        assertTrue(media.contains("const val APIMASTER_BASE = \"https://apimaster.ai/v1\""))
        assertTrue(media.contains("const val FREE = \"pollinations-sana\""))
        assertTrue(media.contains("const val AUTO = \"auto\""))
        assertTrue(media.contains("fun noFreeVideoMessage()"))
        assertTrue(media.contains("HTTP 404"))
    }

    @Test fun theCatalogHoldsOnlyWhatWasMeasured() {
        assertEquals("pollinations-sana", ImageModels.FREE)
        assertTrue(ImageModels.of(ImageModels.FREE).free)
        assertTrue(ImageModels.of(ImageModels.FREE).provider == com.phoneuse.media.GenProvider.POLLINATIONS)
        assertEquals("auto", VideoModels.AUTO)
        assertFalse(VideoModels.of(VideoModels.AUTO).free)
        assertTrue(VideoModels.all.none { it.free })
        // The default image model is the only free one.
        assertEquals(1, ImageModels.all.count { it.free })
    }

    // ---------------------------------------------------------------- 2. the card in the chat

    @Test fun theMediaCardIsDrawnInTheChatAndCannotComeFromShowCard() {
        val spec = main("cards/CardSpec.kt")
        assertTrue(spec.contains("@SerialName(\"media\")"))
        assertTrue(spec.contains("data class MediaCard("))
        assertTrue(spec.contains("val isVideo: Boolean get() = video"))
        assertFalse("a property named kind would collide with the card discriminator", spec.contains("val kind: String"))
        val json = main("cards/CardJson.kt")
        assertTrue(json.contains("is MediaCard ->"))
        assertFalse("show_card must not accept a media card", json.contains("\"media\""))
        val result = main("ui/cards/ResultCard.kt")
        assertTrue(result.contains("is com.phoneuse.cards.MediaCard -> MediaCardView(card, modifier)"))

        val card = MediaCard(
            file = "daisy-image-20261226-131502.jpg",
            mime = "image/jpeg",
            video = false,
            width = 768,
            height = 768,
            title = "a cat",
            source = "무료 · Pollinations Sana (키 없음)",
            seconds = 4.1,
        )
        assertNull(card.validate())
        // Round trip through messages.cards_json.
        val encoded = CardJson.encodeList(listOf(card))
        val decoded = CardJson.decodeList(encoded)
        assertEquals(1, decoded.size)
        val back = decoded[0] as MediaCard
        assertEquals(card.file, back.file)
        assertEquals(768, back.width)
        assertEquals("image/jpeg", back.mime)
        assertFalse(back.isVideo)
        assertTrue(CardJson.summary(card).contains("생성한 그림"))
        assertTrue(CardJson.summary(card.copy(video = true)).contains("생성한 영상"))
        // show_card's strict parser refuses the kind, so only the tool can make one.
        assertTrue(CardJson.parse("""{"kind":"media","file":"x.jpg"}""") is CardParse.Error)
        // Path tricks and bad sizes are refused by validate().
        assertTrue(MediaCard(file = "../x.jpg").validate() != null)
        assertTrue(MediaCard(file = "x.jpg", width = -1).validate() != null)
    }

    @Test fun theCardShowsThePictureWithLargeViewGallerySaveAndShare() {
        val view = main("ui/cards/MediaCardView.kt")
        assertTrue(view.contains("internal fun MediaCardView("))
        assertTrue(view.contains("tr(\"Save to gallery\", \"갤러리 저장\")"))
        assertTrue(view.contains("tr(\"Share\", \"공유\")"))
        assertTrue(view.contains("tr(\"View large\", \"크게 보기\")"))
        assertTrue(view.contains("private fun MediaViewer("))
        assertTrue(view.contains("GeneratedMedia.saveToGallery("))
        assertTrue(view.contains("Intent.ACTION_SEND"))
        assertTrue(view.contains("FileProvider") || view.contains("GeneratedMedia.uri("))

        val store = main("files/GeneratedMedia.kt")
        assertTrue(store.contains("object GeneratedMedia"))
        assertTrue(store.contains("const val DIR = \"generated\""))
        assertTrue(store.contains("MediaStore.Images.Media.EXTERNAL_CONTENT_URI"))
        assertTrue(store.contains("MediaStore.MediaColumns.RELATIVE_PATH"))
        assertTrue(store.contains("Environment.DIRECTORY_PICTURES"))
        assertTrue(store.contains("fun saveToGallery(context: Context, name: String, mime: String): Boolean"))
        val paths = file("src/main/res/xml/attachment_paths.xml")
        assertTrue(paths.contains("<files-path name=\"generated\" path=\"generated/\" />"))
    }

    // ---------------------------------------------------------------- 3. the setting and its screen

    @Test fun theGenerationSettingsAreStoredWithFreeDefaults() = runBlocking {
        val prefs = MemoryPrefs()
        val settings = SettingsStore(prefs, PlainBox())
        assertEquals("pollinations-sana", settings.genImageModel.first())
        assertEquals("auto", settings.genVideoModel.first())
        settings.setGenImageModel("gemini-3.1-flash-image")
        assertEquals("gemini-3.1-flash-image", settings.genImageModel.first())
        settings.setGenImageModel("nonsense")
        assertEquals("pollinations-sana", settings.genImageModel.first())
        settings.setGenVideoModel("apimaster:seedance-2.0-mini")
        assertEquals("apimaster:seedance-2.0-mini", settings.genVideoModel.first())
        settings.setGenVideoModel("nonsense")
        assertEquals("auto", settings.genVideoModel.first())
        val store = main("app/SettingsStore.kt")
        assertTrue(store.contains("val genImageModel: Flow<String>"))
        assertTrue(store.contains("suspend fun setGenImageModel(v: String)"))
        assertTrue(store.contains("val genVideoModel: Flow<String>"))
        assertTrue(store.contains("suspend fun setGenVideoModel(v: String)"))
        assertTrue(store.contains("GEN_IMAGE_MODEL = stringPreferencesKey(\"gen_image_model\")"))
        assertTrue(store.contains("GEN_VIDEO_MODEL = stringPreferencesKey(\"gen_video_model\")"))
    }

    @Test fun settingsShowTheImageAndVideoModelChoicesAndTheMeasuredStatus() {
        val screen = main("ui/settings/SettingsScreen.kt")
        assertTrue(screen.contains("Section(tr(\"Image & video\", \"그림·영상 만들기\"))"))
        assertTrue(screen.contains("tr(\"Image model\", \"이미지 생성 모델\")"))
        assertTrue(screen.contains("tr(\"Video model\", \"영상 생성 모델\")"))
        assertTrue(screen.contains("tr(\"Generation status\", \"생성 상태\")"))
        assertTrue(screen.contains("Choice.GEN_IMAGE_MODEL"))
        assertTrue(screen.contains("Choice.GEN_VIDEO_MODEL"))
        assertTrue(screen.contains("settings.setGenImageModel(v)"))
        assertTrue(screen.contains("settings.setGenVideoModel(v)"))
        assertTrue(screen.contains("Free Tier limit 0"))
        val choices = main("ui/settings/SettingsChoices.kt")
        assertTrue(choices.contains("GEN_IMAGE_MODEL, GEN_VIDEO_MODEL"))
        assertTrue(choices.contains("val GEN_IMAGE_LABELS"))
        assertTrue(choices.contains("val GEN_VIDEO_LABELS"))
        assertTrue(choices.contains("ImageModels.all.map"))
        assertTrue(choices.contains("VideoModels.all.map"))
    }

    @Test fun theVideoToolSaysHonestlyThatNoFreeRouteExists() = runBlocking {
        val module = MediaGenModule(context = null, generator = MediaGenerator(OkHttpClient()))
        val ctx = object : ToolContext {
            override val screen: CompressedScreen? = null
            override suspend fun settled(head: String, afterTool: String?, launched: String?): ToolResult =
                ToolResult("", null, null, null)
        }
        val out = module.run("create_video", buildJsonObject { put("prompt", "a cat walking in a garden") }, ctx)
        assertTrue(out.output, out.output.startsWith("ERROR: "))
        assertTrue(out.output, out.output.contains("무료로 열리지 않아요"))
        assertTrue(out.output, out.output.contains("HTTP 404") && out.output.contains("HTTP 429") && out.output.contains("HTTP 403"))
        assertNull("no card is shown when nothing was made", out.card)
        assertTrue(module.handles("create_image"))
        assertTrue(module.handles("create_video"))
        assertEquals(listOf("create_image", "create_video"), module.specs.map { it.name })
        assertEquals(setOf("create_image", "create_video"), module.userText)
        // A blank prompt is refused before any call.
        val blank = module.run("create_image", buildJsonObject { put("prompt", "   ") }, ctx)
        assertTrue(blank.output.startsWith("ERROR: "))
    }

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("versionCode = 96"))
        assertTrue(build.contains("versionName = \"0.0.96\""))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.96] - 2026-12-26"))
        assertTrue(changelog.contains("create_image"))
        assertTrue(changelog.contains("Pollinations Sana"))
        assertTrue(changelog.contains("갤러리 저장"))
    }

    private class MemoryPrefs : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val lock = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            lock.withLock { transform(state.value).also { state.value = it } }
    }

    private class PlainBox : SecretBox {
        override fun seal(plain: String) = "sealed:$plain"
        override fun open(sealed: String): String? = sealed.removePrefix("sealed:").takeIf { sealed.startsWith("sealed:") }
    }
}
