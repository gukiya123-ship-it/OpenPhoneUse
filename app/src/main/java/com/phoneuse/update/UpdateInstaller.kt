package com.phoneuse.update

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.phoneuse.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * The install half of the in-app update: fetches the release's APK into the app's own cache and hands it to the
 * system installer.
 *
 * Android installs nothing silently for an ordinary app, so the last step is the system's own "설치" screen — the app
 * only saves the download and opens that screen with a content:// URI (the [FileProvider] declared for
 * `cache/updates`). Opening it needs the user's one-time "install unknown apps" permission, which
 * [canInstall] reads and [permissionIntent] asks for.
 */
object UpdateInstaller {

    const val APK_TYPE = "application/vnd.android.package-archive"

    /** The authority that serves the downloaded APK: the manifest provider and `res/xml/update_paths.xml`. */
    fun authority(context: Context): String = "${context.packageName}.updates"

    fun folder(context: Context): File = File(context.cacheDir, "updates")

    /** "Install unknown apps" for this app: granted once, remembered by the system. */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** The system screen that grants [canInstall]; the app's own page where the phone has it. */
    fun permissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    /** The app's details page, the fallback when a phone has no per-app unknown-sources screen. */
    fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

    /**
     * Downloads [release]'s APK into `cache/updates`, reporting bytes as they arrive, and checks that the file is this
     * app's own, newer build before it is offered to the installer. Throws [IOException] with a line for the user.
     */
    suspend fun download(
        context: Context,
        http: OkHttpClient,
        release: AppRelease,
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        val apk = release.apk ?: throw IOException(tr("This release has no APK", "이 버전에는 APK가 없어요"))
        val dir = folder(context).apply { mkdirs() }
        val file = File(dir, "${safeName(release.tag)}.apk")
        val part = File(dir, "${file.name}.part")
        // The same release, already downloaded whole and still this app's own signed build: reused as it is. Starting
        // the same download again would only cost the user data and time (and a second install prompt).
        val complete = file.isFile && file.length() > 0 && (apk.size <= 0 || file.length() == apk.size)
        if (complete && reusable(context, release, file)) {
            // An older version's file is only taking space.
            dir.listFiles()?.forEach { if (it.name != file.name) it.delete() }
            return@withContext file
        }
        // One downloaded APK is all this folder holds; the .part is rewritten by the download below.
        dir.listFiles()?.forEach { if (it.name != part.name) it.delete() }

        val request = Request.Builder()
            .url(apk.url)
            .header("User-Agent", UpdateChecker.USER_AGENT)
            .header("Accept", "application/octet-stream")
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException(tr("Download failed (HTTP ${response.code})", "다운로드에 실패했어요 (HTTP ${response.code})"))
            }
            val body = response.body
            val total = body.contentLength().takeIf { it > 0 } ?: apk.size
            part.delete()
            var done = 0L
            try {
                body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            done += read
                            onProgress(done, total)
                        }
                    }
                }
            } catch (e: IOException) {
                part.delete()
                throw e
            }
        }
        if (apk.size > 0 && part.length() != apk.size) {
            part.delete()
            throw IOException(tr("The download is incomplete · try again", "다운로드가 중간에 끊겼어요 · 다시 시도해 주세요"))
        }
        if (!part.renameTo(file)) {
            throw IOException(tr("Couldn't save the download", "내려받은 파일을 저장하지 못했어요"))
        }
        verify(context, release, file)
        file
    }

    /** Whether [file] is a whole, installable download of [release]: this app's package, a newer build, same key. */
    private fun reusable(context: Context, release: AppRelease, file: File): Boolean =
        runCatching {
            verify(context, release, file)
            true
        }.getOrDefault(false)

    /** The archive is this app's own package, a build above the installed one, and signed with the same key. */
    private fun verify(context: Context, release: AppRelease, file: File) {
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(
            file.path,
            PackageManager.GET_META_DATA or PackageManager.GET_SIGNING_CERTIFICATES,
        )
        if (archive == null) {
            file.delete()
            throw IOException(tr("The file is not an installable app", "설치할 수 있는 앱 파일이 아니에요"))
        }
        if (archive.packageName != context.packageName) {
            file.delete()
            throw IOException(tr("The file is a different app", "다른 앱의 파일이라 설치할 수 없어요"))
        }
        val installed = runCatching { pm.getPackageInfo(context.packageName, 0).longVersionCode }.getOrDefault(0L)
        if (archive.longVersionCode <= installed) {
            file.delete()
            throw IOException(
                tr(
                    "The downloaded build (v${release.version}) isn't newer than the one installed · nothing was replaced",
                    "내려받은 빌드(v${release.version})가 지금 설치된 빌드보다 새롭지 않아요 · 아무것도 바꾸지 않았어요",
                ),
            )
        }
        // A build signed with another key cannot install over this app at all; say so here instead of letting the
        // installer fail with a bare "App not installed".
        val mine = signers(pm, context.packageName)
        val theirs = signersOf(archive)
        if (mine.isNotEmpty() && theirs.isNotEmpty() && mine.intersect(theirs).isEmpty()) {
            file.delete()
            throw IOException(
                tr(
                    "This APK is signed with a different key · it can't replace the installed app",
                    "다른 키로 서명된 APK예요 · 지금 설치된 앱 위에 덮어설 수 없어요",
                ),
            )
        }
        // v0.0.84: a stated SHA-256 must match the file byte for byte (the personal channel and our releases state it).
        val expected = release.sha256?.trim()?.lowercase()?.takeIf { it.length == 64 }
        if (expected != null) {
            val actual = fileDigest(file)
            if (actual != expected) {
                file.delete()
                throw IOException(
                    tr(
                        "The download's SHA-256 doesn't match · nothing was installed",
                        "내려받은 파일의 SHA-256이 맞지 않아요 · 아무것도 설치하지 않았어요",
                    ),
                )
            }
        }
    }

    /** SHA-256 of a whole file as lowercase hex. */
    private fun fileDigest(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    /**
     * Opens the system installer on [file]; false when the phone has nothing that can install an APK.
     *
     * Three ways, strongest first:
     *  1. `PackageInstaller`: a session the app writes the APK into, committed with a [android.app.PendingIntent]. The
     *     system shows its own "설치?" dialog for the file it already holds, so an installer app never opens empty
     *     ("0 files selected") and the round trip through a content URI is skipped entirely.
     *  2. `ACTION_INSTALL_PACKAGE` with the [FileProvider] URI, as data, clip data and EXTRA_STREAM. This is the path
     *     the system installer reads for a plain APK.
     *  3. `ACTION_VIEW`, the oldest contract, for a phone whose package installer refused the session.
     *
     * The URI goes in three ways on purpose: the data URI is what the system installer reads, the clip data is what
     * an installer app ("Install with Options" and the like) reads the incoming file from, and without it the screen
     * opens with "0 files selected"; EXTRA_STREAM is the older contract for the same thing.
     */
    fun openInstaller(context: Context, file: File): Boolean {
        if (installWithSession(context, file)) return true
        val uri = runCatching { FileProvider.getUriForFile(context, authority(context), file) }.getOrNull() ?: return false
        val clip = ClipData.newUri(context.contentResolver, file.name, uri)
        fun launch(intent: Intent): Boolean = try {
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
        val install = Intent(Intent.ACTION_INSTALL_PACKAGE)
            .setData(uri)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, false)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        install.clipData = clip
        if (launch(install)) return true
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_TYPE)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        view.clipData = clip
        return launch(view)
    }

    /**
     * The system's own install flow for an APK the app already has: a `PackageInstaller` session, the file written
     * into it, and a `PendingIntent` that opens the confirm dialog. False when the session cannot be opened (no
     * "install unknown apps" permission, a phone that refuses sessions), so [openInstaller] can fall back.
     */
    private fun installWithSession(context: Context, file: File): Boolean = runCatching {
        if (!canInstall(context)) return false
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(file.length())
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            file.inputStream().use { input ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    input.copyTo(out, 64 * 1024)
                    session.fsync(out)
                }
            }
            val result = Intent(context, UpdateInstallReceiver::class.java)
                .setAction(UpdateInstallReceiver.ACTION_INSTALLED)
                .putExtra(UpdateInstallReceiver.EXTRA_SESSION, id)
            // Mutable on Android 12+: the system fills in the status; immutable is all older versions need.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, id, result, flags)
            session.commit(pending.intentSender)
        }
        true
    }.getOrDefault(false)

    private fun signers(pm: PackageManager, packageName: String): Set<String> = runCatching {
        val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        info.signingInfo?.apkContentsSigners.orEmpty().map { digest(it.toByteArray()) }.toSet()
    }.getOrDefault(emptySet())

    private fun signersOf(archive: PackageInfo): Set<String> =
        runCatching { archive.signingInfo?.apkContentsSigners.orEmpty().map { digest(it.toByteArray()) }.toSet() }
            .getOrDefault(emptySet())

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /** A tag is a file name here: `v0.0.29` and nothing that could climb out of the folder. */
    private fun safeName(tag: String): String =
        tag.replace(Regex("""[^A-Za-z0-9._-]"""), "_").take(40).ifEmpty { "update" }
}
