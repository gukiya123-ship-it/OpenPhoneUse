import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.aboutlibraries)
}

// This fork's fixed signing key, committed under app/openphoneuse-signing/. Every build is signed with it, so a new
// APK installs as an update over the previous one. It is not the key upstream releases use and holds no store identity.
val forkSigning = Properties().apply {
    val file = rootProject.file("app/openphoneuse-signing/signing.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}

android {
    namespace = "com.phoneuse"
    compileSdk = 37

    defaultConfig {
        // A separate app from the upstream OpenPhoneUse build: it installs beside it, with its own name (폰유즈).
        applicationId = "com.phoneuse.kr"
        minSdk = 30
        targetSdk = 36
        // Raise both for every build handed out; Android only accepts an update with a higher versionCode.
        versionCode = 101
        versionName = "0.1.01"
        // sherpa-onnx ships four ABIs; this build only ever runs on the owner's phone (arm64), so the other three
        // are not packaged and the download stays a download rather than a wait.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // The release key stays outside the repository: in ~/.openphoneuse/keystore.properties on the maintainer's
    // machine, or in RELEASE_* environment variables in the release workflow. A build without either stays unsigned.
    val releaseKeys = Properties().apply {
        val file = File(System.getProperty("user.home"), ".openphoneuse/keystore.properties")
        if (file.isFile) file.inputStream().use { load(it) }
        mapOf(
            "storeFile" to "RELEASE_STORE_FILE",
            "storePassword" to "RELEASE_STORE_PASSWORD",
            "keyAlias" to "RELEASE_KEY_ALIAS",
            "keyPassword" to "RELEASE_KEY_PASSWORD",
        ).forEach { (key, env) -> System.getenv(env)?.takeIf { it.isNotEmpty() }?.let { setProperty(key, it) } }
    }
    signingConfigs {
        if (releaseKeys.isNotEmpty()) create("release") {
            storeFile = file(releaseKeys.getProperty("storeFile"))
            storePassword = releaseKeys.getProperty("storePassword")
            keyAlias = releaseKeys.getProperty("keyAlias")
            keyPassword = releaseKeys.getProperty("keyPassword")
        }
        if (forkSigning.isNotEmpty()) create("fork") {
            storeFile = file(forkSigning.getProperty("storeFile"))
            storePassword = forkSigning.getProperty("storePassword")
            keyAlias = forkSigning.getProperty("keyAlias")
            keyPassword = forkSigning.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug {
            // Replaces AGP's per-machine debug key, so a debug APK is also an in-place update.
            signingConfig = signingConfigs.findByName("fork")
        }
        release {
            // -PnoMinify builds without R8 for a machine whose per-process limits it cannot meet; the committed
            // setting stays on, so a normal release is shrunk and obfuscated.
            val shrink = (findProperty("noMinify") == null)
            isMinifyEnabled = shrink
            isShrinkResources = shrink
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.findByName("fork")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        // User-facing text follows the device language (i18n/Lang); tests pin it to Korean.
        unitTests.all {
            it.systemProperty("user.language", "ko")
            it.systemProperty("user.country", "KR")
            // v0.0.84: the whole suite (2,900+ tests) keeps its fixtures in memory; the default worker heap ran out
            // on a small build machine, so the test JVM gets a fixed 900 MB.
            it.maxHeapSize = "900m"
        }
    }
    // Compressed dex keeps the download small enough to attach to an email (about 75MB uncompressed).
    packaging {
        dex { useLegacyPackaging = true }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    defaultConfig {
        // A personal build may ship with the owner's own key as the starting value of the CheaperInference field, so
        // the app works the moment it is installed. The key comes from local.properties (never committed) or the
        // environment, and is empty in every build that leaves it out - a public release carries no key at all.
        val ciKey = (rootProject.file("local.properties").takeIf { it.isFile }?.let { file ->
            Properties().apply { file.inputStream().use { load(it) } }.getProperty("cheaperinference.apiKey")
        } ?: System.getenv("CHEAPERINFERENCE_API_KEY")).orEmpty()
        buildConfigField("String", "CHEAPERINFERENCE_KEY", "\"$ciKey\"")
        // The owner's OpenLux key (v0.0.68): the lowest-price router at https://api.openlux.ai/v1, the server this
        // personal build starts on. Same rules as the key above: local.properties (never committed) or the
        // environment; a public build carries none.
        val openluxKey = (rootProject.file("local.properties").takeIf { it.isFile }?.let { file ->
            Properties().apply { file.inputStream().use { load(it) } }.getProperty("openlux.apiKey")
        } ?: System.getenv("OPENLUX_API_KEY")).orEmpty()
            .trim()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "OPENLUX_KEY", "\"$openluxKey\"")
        // v0.0.85: the owner's APIMaster key (https://apimaster.ai/v1, gpt-6.2-sol / gpt-6-luna), the server every
        // owner app moved to. Same rules as the keys above: local.properties (never committed) or the environment;
        // a public build carries none (a personal APK gets it by injecting assets/personal.properties after build).
        val apimasterKey = (rootProject.file("local.properties").takeIf { it.isFile }?.let { file ->
            Properties().apply { file.inputStream().use { load(it) } }.getProperty("apimaster.apiKey")
        } ?: System.getenv("APIMASTER_API_KEY")).orEmpty()
            .trim()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "APIMASTER_KEY", "\"$apimasterKey\"")
        val kuaimixKey = (rootProject.file("local.properties").takeIf { it.isFile }?.let { file ->
            Properties().apply { file.inputStream().use { load(it) } }.getProperty("kuaimix.apiKey")
        } ?: System.getenv("KUAIAPI_MIX_KEY")).orEmpty()
            .trim()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "KUAIMIX_KEY", "\"$kuaimixKey\"")
        val opencheapKey = (rootProject.file("local.properties").takeIf { it.isFile }?.let { file ->
            Properties().apply { file.inputStream().use { load(it) } }.getProperty("opencheap.apiKey")
        } ?: System.getenv("OPENCHEAP_API_KEY")).orEmpty()
            .trim()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "OPENCHEAP_KEY", "\"$opencheapKey\"")
        // v0.0.97: the owner's UnoRouter key (https://api.unorouter.com/v1, gpt-6.2-sol / gpt-6-luna), the server
        // every owner app now starts on. Same rules: local.properties (never committed) or the environment; a public
        // build carries none (a personal APK gets it by injecting assets/personal.properties after the build).
        val unorouterKey = (rootProject.file("local.properties").takeIf { it.isFile }?.let { file ->
            Properties().apply { file.inputStream().use { load(it) } }.getProperty("unorouter.apiKey")
        } ?: System.getenv("UNOROUTER_API_KEY")).orEmpty()
            .trim()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "UNOROUTER_KEY", "\"$unorouterKey\"")
        // The owner's own Gemini (AI Studio) key, for a personal build only: it is the direct lane of the main agent
        // (see HybridModel) and the call feature's Live key. Same rules as the key above: local.properties (never
        // committed) or the environment, and empty in every build that leaves it out - a public release carries none.
        val geminiKey = (rootProject.file("local.properties").takeIf { it.isFile }?.let { file ->
            Properties().apply { file.inputStream().use { load(it) } }.getProperty("gemini.apiKey")
        } ?: System.getenv("GEMINI_LIVE_API_KEY")).orEmpty()
            .trim()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "GEMINI_LIVE_KEY", "\"$geminiKey\"")
        // A personal build's own update channel (a small JSON with versionCode/versionName/downloadUrl). It is empty
        // unless this machine passes it, so the public build never points anywhere but GitHub releases.
        val personalUpdate = (rootProject.file("local.properties").takeIf { it.isFile }?.let { file ->
            Properties().apply { file.inputStream().use { load(it) } }.getProperty("personal.updateUrl")
        } ?: System.getenv("PERSONAL_UPDATE_URL")).orEmpty().trim()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "PERSONAL_UPDATE_URL", "\"$personalUpdate\"")
        // The PC remote agent's address store (v0.0.76): the private ntfy topic it publishes to, and its Bearer
        // token. Both are the owner's own, so neither is in this repository: a personal build reads them from
        // local.properties (never committed), a public build carries "" and the address and token come from
        // Settings › PC 원격제어.
        fun personalProp(key: String, env: String): String =
            (rootProject.file("local.properties").takeIf { it.isFile }?.let { file ->
                Properties().apply { file.inputStream().use { load(it) } }.getProperty(key)
            } ?: System.getenv(env)).orEmpty().trim()
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
        buildConfigField("String", "PC_SYNC_TOPIC", "\"${personalProp("pc.syncTopic", "PC_SYNC_TOPIC")}\"")
        buildConfigField("String", "PC_TOKEN", "\"${personalProp("pc.token", "PC_TOKEN")}\"")
        // v0.0.84: the PC's tailnet address (pc-remote 3.7.0), used when Settings has no address typed.
        buildConfigField("String", "PC_URL", "\"${personalProp("pc.url", "PC_URL")}\"")
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.text.google.fonts)
    implementation(libs.activity.compose)
    implementation(libs.fragment) // A library brings 1.1.0, too old for registerForActivityResult (release lint).
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    // Shizuku (v0.0.79): when Shizuku is running and this app is allowed, shell commands (the background display
    // and the one-tap permission script) run through its user service. The provider delivers Shizuku's binder.
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.datastore.preferences)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.service)
    implementation(libs.savedstate)
    implementation(libs.exifinterface)
    implementation(libs.osmdroid)
    implementation(libs.window)
    // Place routines: geofences (Galaxy phones have Play services; without them place routines are off).
    implementation(libs.play.services.location)
    // Home-screen widgets (widget/): Glance, and WorkManager for the Today brief's background refresh.
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    implementation(libs.work.runtime)
    // Claude (Anthropic API key). Its Jackson Kotlin module needs kotlin-reflect at the compiler's version.
    implementation(libs.anthropic.java)
    implementation(libs.kotlin.reflect)
    // On-device neural TTS for call mode (Supertonic 3 through sherpa-onnx). The archive carries the arm64 native
    // libraries only (app/libs/sherpa-onnx-2.0.4-arm64.aar, cut from the upstream 2.0.4 release).
    implementation(files("libs/sherpa-onnx-2.0.4-arm64.aar"))

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // Runs the chat.db schema and its FTS queries on real SQLite in JVM tests.
    testImplementation(libs.sqlite.jdbc)
}
