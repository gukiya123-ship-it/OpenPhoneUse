package com.phoneuse.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.BuildConfig
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.MonoStyle
import com.phoneuse.ui.theme.PuSwitch
import com.phoneuse.ui.theme.pu
import com.phoneuse.update.AppRelease
import com.phoneuse.update.AutoUpdater
import com.phoneuse.update.ReleaseNotes
import com.phoneuse.update.SemVer
import com.phoneuse.update.UpdateChecker
import com.phoneuse.update.UpdateInstaller
import com.phoneuse.update.UpdateText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File

/** The aqua the overlay work uses (#00CEC8), so the update button reads as part of the same app. */
private val Aqua = Color(0xFF2FD8CC)
private val AquaInk = Color(0xFF06211F)
private val AquaTextLight = Color(0xFF04726D)
private val AquaTextDark = Color(0xFF7BF1E7)

/**
 * Settings › About › the update block: the current version, one button, and whatever the button is doing.
 *
 * The button is the whole update: it asks GitHub for this fork's newest release, downloads its APK into the app's
 * cache, and opens the system installer (Android has no silent install for an ordinary app, so the last tap is the
 * system's own "설치"). The card opens on the answer — a silent check runs when the screen comes up — and says
 * "최신 버전이에요" when there is nothing to do.
 */
@Composable
fun UpdateCard(
    http: OkHttpClient,
    scope: CoroutineScope,
    resumeTick: Int = 0,
    first: Boolean = false,
    modifier: Modifier = Modifier,
    /** Settings "자동 업데이트" (on by default): the app updates itself when it starts, without this card. */
    autoUpdate: Boolean = true,
    onAutoUpdate: (Boolean) -> Unit = {},
) {
    val c = pu
    val context = LocalContext.current
    val current = remember { SemVer.parse(BuildConfig.VERSION_NAME) ?: SemVer(0, 0, 0) }
    var state by remember { mutableStateOf<UpdateState>(UpdateState.Idle) }
    var download by remember { mutableStateOf<Download?>(null) }
    var pending by remember { mutableStateOf<AppRelease?>(null) }
    var askPermission by remember { mutableStateOf(false) }

    fun check(quiet: Boolean = false) {
        if (state is UpdateState.Checking) return
        // The user asked for this one: a build the automatic check is keeping quiet is offered again from now.
        if (!quiet) AutoUpdater.forgetOffer(context)
        state = UpdateState.Checking
        scope.launch {
            // v0.0.89: the owner's own channel (latest.json) answers first on a personal build — the same file the
            // automatic updater reads. GitHub's newest release is still v0.0.84, so asking GitHub first showed
            // "최신 버전이에요 (v0.0.84)" on a v0.0.88 build. An unreadable file falls through to the GitHub check.
            val personalUrl = com.phoneuse.update.PersonalUpdates.url()
            if (personalUrl.isNotBlank()) {
                val body = fetchPersonal(http, personalUrl)
                if (body != null) {
                    val installed = runCatching {
                        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
                    }.getOrDefault(0L)
                    when (val personal = com.phoneuse.update.PersonalUpdates.outcome(body, installed, current)) {
                        is UpdateChecker.Outcome.Available -> {
                            state = UpdateState.Available(personal.release)
                            return@launch
                        }
                        is UpdateChecker.Outcome.UpToDate -> {
                            state = UpdateState.UpToDate(personal.latest)
                            return@launch
                        }
                        else -> Unit
                    }
                }
            }
            state = when (val outcome = UpdateChecker(http, current).check()) {
                is UpdateChecker.Outcome.Available -> UpdateState.Available(outcome.release)
                is UpdateChecker.Outcome.UpToDate -> UpdateState.UpToDate(outcome.latest)
                is UpdateChecker.Outcome.NoApk -> UpdateState.Failed(
                    tr(
                        "v${outcome.release.version} has no APK attached",
                        "v${outcome.release.version}에 설치할 APK가 없어요",
                    ),
                )
                UpdateChecker.Outcome.NoReleases -> UpdateState.Failed(
                    tr("No release has been published yet", "아직 올라온 릴리스가 없어요"),
                )
                is UpdateChecker.Outcome.Failed -> if (quiet) UpdateState.Idle else UpdateState.Failed(UpdateChecker.message(outcome))
            }
        }
    }

    fun install(release: AppRelease) {
        // v0.0.84: all builds update from the public GitHub release (same package and fixed signing key keep the
        // keys saved in settings); installable() stays as the one place that decides.
        if (!com.phoneuse.update.UpdateChannel.installable(release)) {
            state = UpdateState.Failed(
                tr(
                    "This build can't be installed over the current app",
                    "지금 앱 위에는 이 빌드를 설치할 수 없어요",
                ),
            )
            return
        }
        // The one-time system permission first: without it the install screen cannot open at all.
        if (!UpdateInstaller.canInstall(context)) {
            pending = release
            askPermission = true
            return
        }
        state = UpdateState.Downloading(release)
        val declared = release.apk?.size ?: 0L
        download = Download(0, declared, declared)
        scope.launch {
            try {
                val file = UpdateInstaller.download(context, http, release) { done, total -> download = Download(done, total) }
                download = null
                state = UpdateState.Installing(release, file)
                if (!UpdateInstaller.openInstaller(context, file)) {
                    state = UpdateState.Failed(tr("Couldn't open the install screen", "설치 화면을 열지 못했어요"))
                }
            } catch (e: CancellationException) {
                download = null
                throw e
            } catch (e: Exception) {
                download = null
                state = UpdateState.Failed(e.message ?: tr("Couldn't download the update", "업데이트를 내려받지 못했어요"))
            }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val release = pending
        pending = null
        when {
            release == null -> Unit
            UpdateInstaller.canInstall(context) -> install(release)
            else -> state = UpdateState.Failed(
                tr(
                    "Allow “install unknown apps” for this app to update",
                    "업데이트하려면 이 앱의 ‘출처를 알 수 없는 앱 설치’를 허용해 주세요",
                ),
            )
        }
    }

    LaunchedEffect(Unit) { check(quiet = true) }

    // Back from the system's permission screen: the answer arrives as a resume, so the download starts here even on
    // phones whose screen returns no result.
    LaunchedEffect(resumeTick) {
        val release = pending ?: return@LaunchedEffect
        if (UpdateInstaller.canInstall(context)) {
            pending = null
            install(release)
        }
    }

    val available = when (val s = state) {
        is UpdateState.Available -> s.release
        is UpdateState.Downloading -> s.release
        is UpdateState.Installing -> s.release
        else -> null
    }
    val label = when (val s = state) {
        UpdateState.Idle -> tr("Check for updates", "업데이트 확인")
        UpdateState.Checking -> tr("Checking…", "확인 중…")
        is UpdateState.Available -> tr("Update now", "지금 업데이트")
        is UpdateState.UpToDate -> tr("Check again", "다시 확인")
        is UpdateState.Downloading -> tr("Downloading…", "내려받는 중…")
        is UpdateState.Installing -> tr("Reopen install screen", "설치 화면 다시 열기")
        is UpdateState.Failed -> tr("Try again", "다시 시도")
    }
    val filled = state is UpdateState.Available
    val busy = state is UpdateState.Checking || state is UpdateState.Downloading
    val canPress = state !is UpdateState.Downloading

    Column(modifier.fillMaxWidth()) {
        if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(c.lineSoft))
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("App update", "앱 업데이트"), fontSize = 15.sp, color = c.text)
                    Text(
                        statusLine(state, download, current),
                        fontSize = 12.5.sp,
                        color = when (state) {
                            is UpdateState.Failed -> c.danger
                            is UpdateState.Available -> if (c.dark) AquaTextDark else AquaTextLight
                            else -> c.textSub
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text("v${BuildConfig.VERSION_NAME}", style = MonoStyle, fontSize = 13.5.sp, color = c.textSub)
            }

            if (available != null && state !is UpdateState.Installing) {
                val notes = remember(available.tag) { ReleaseNotes.summary(available.notes) }
                if (notes.isNotEmpty()) {
                    Text(
                        notes,
                        Modifier
                            .padding(top = 8.dp)
                            .fillMaxWidth()
                            .then(
                                if (available.pageUrl != null) {
                                    Modifier.clickable(role = Role.Button) {
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(available.pageUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    }
                                } else Modifier,
                            ),
                        fontSize = 12.5.sp,
                        color = c.textSub,
                        lineHeight = 18.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            val shown = download
            if (shown != null && state is UpdateState.Downloading) {
                val total = if (shown.total > 0) shown.total else shown.declared
                val fraction = if (total > 0) (shown.done.toFloat() / total).coerceIn(0f, 1f) else 0f
                Box(
                    Modifier
                        .padding(top = 10.dp)
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(c.sunken),
                ) {
                    Box(Modifier.fillMaxWidth(fraction).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Aqua))
                }
            }

            // A build with the owner's keys compiled in: the automatic updater stays out of its way, and the card says
            // why, so a public (keyless) release can never replace it by itself.
            com.phoneuse.update.UpdateChannel.personalNote(com.phoneuse.i18n.Lang.korean)?.let { note ->
                Text(
                    note,
                    Modifier
                        .padding(top = 10.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.accentSoft)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = c.accentText,
                )
            }

            // The one switch: off means an update is only installed when this button is pressed.
            Row(
                Modifier.padding(top = 8.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(tr("Update automatically", "자동 업데이트"), fontSize = 13.5.sp, color = c.text)
                    Text(
                        tr(
                            "Checks when the app opens, downloads the new build and opens the install screen by itself",
                            "앱을 열 때 새 빌드를 확인해 내려받고 설치 화면까지 알아서 열어요",
                        ),
                        fontSize = 11.5.sp,
                        color = c.textSub,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                PuSwitch(autoUpdate, onAutoUpdate, label = tr("Update automatically", "자동 업데이트"))
            }

            Row(Modifier.padding(top = 10.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                UpdateButton(
                    label = label,
                    onClick = {
                        when (val s = state) {
                            UpdateState.Idle, is UpdateState.UpToDate, is UpdateState.Failed -> check()
                            is UpdateState.Available -> install(s.release)
                            is UpdateState.Installing -> {
                                if (!UpdateInstaller.openInstaller(context, s.file)) {
                                    Toast.makeText(context, tr("Couldn't open the install screen", "설치 화면을 열지 못했어요"), Toast.LENGTH_LONG).show()
                                }
                            }
                            else -> Unit
                        }
                    },
                    enabled = canPress,
                    loading = busy,
                    filled = filled,
                    modifier = Modifier.weight(1f),
                )
            }

            if (state is UpdateState.Installing) {
                Text(
                    tr(
                        "Tap “Install” on the system screen — the app restarts by itself afterwards.",
                        "시스템 화면에서 ‘설치’를 누르면 끝나요 · 앱은 저절로 다시 시작돼요",
                    ),
                    Modifier.padding(top = 8.dp),
                    fontSize = 12.sp,
                    color = c.textSub,
                )
            }
        }
    }

    if (askPermission) {
        AlertDialog(
            onDismissRequest = {
                askPermission = false
                pending = null
            },
            containerColor = c.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text(tr("Allow updates to install", "업데이트 설치를 허용해 주세요"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text) },
            text = {
                Text(
                    tr(
                        "Android asks this once per app. Allow “install unknown apps” for Daisy, and from then on the update button opens the install screen by itself — only builds from this repository's releases are ever offered.",
                        "안드로이드가 앱마다 한 번만 물어봐요. 데이지의 ‘출처를 알 수 없는 앱 설치’를 허용해 두면, 그다음부터는 업데이트 버튼만 누르면 설치 화면이 열려요. 이 저장소의 릴리스에 올라온 빌드만 받아요.",
                    ),
                    fontSize = 14.sp,
                    color = c.text2,
                    lineHeight = 21.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askPermission = false
                    try {
                        permission.launch(UpdateInstaller.permissionIntent(context))
                    } catch (e: ActivityNotFoundException) {
                        runCatching { context.startActivity(UpdateInstaller.appDetailsIntent(context)) }
                    }
                }) { Text(tr("Open settings", "설정 열기"), color = c.accentText) }
            },
            dismissButton = {
                TextButton(onClick = {
                    askPermission = false
                    pending = null
                }) { Text(tr("Not now", "나중에"), color = c.text) }
            },
        )
    }
}

/** v0.0.89: one GET of the personal latest.json; null when it could not be read (then GitHub answers). */
private suspend fun fetchPersonal(http: OkHttpClient, url: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching {
        val request = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", UpdateChecker.USER_AGENT)
            .build()
        http.newCall(request).execute().use { response -> if (response.isSuccessful) response.body?.string() else null }
    }.getOrNull()
}

/** The card's one line under the title. */
private fun statusLine(state: UpdateState, download: Download?, current: SemVer): String = when (state) {
    UpdateState.Idle -> tr("Gets the newest build from GitHub", "GitHub에서 새 빌드를 받아 설치해요")
    UpdateState.Checking -> tr("Asking GitHub…", "GitHub에 물어보는 중…")
    is UpdateState.Available -> {
        val size = state.release.apk?.size ?: 0L
        if (size > 0) "v${state.release.version} · ${UpdateText.size(size)}" else "v${state.release.version}"
    }
    is UpdateState.UpToDate -> tr("You're on the newest version (v${current})", "최신 버전이에요 (v${current})")
    is UpdateState.Downloading -> download?.let { UpdateText.progress(it.done, if (it.total > 0) it.total else it.declared) }
        ?: tr("Downloading…", "내려받는 중…")
    is UpdateState.Installing -> tr("Tap “Install” on the system screen", "시스템 설치 화면에서 ‘설치’를 눌러 주세요")
    is UpdateState.Failed -> state.message
}

/** A button in the overlay's aqua; outline when there is nothing to install yet. */
@Composable
private fun UpdateButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    loading: Boolean,
    filled: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    val ink = if (filled) AquaInk else pu.text
    Box(
        modifier
            .height(46.dp)
            .clip(shape)
            .background(if (filled) (if (enabled) Aqua else Aqua.copy(alpha = 0.4f)) else pu.inputBorder.copy(alpha = 0.18f))
            .then(if (filled) Modifier else Modifier.border(1.dp, pu.inputBorder, shape))
            .clickable(enabled = enabled && !loading, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), color = ink, strokeWidth = 2.dp)
        } else {
            Text(label, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = ink)
        }
    }
}

private sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    data class UpToDate(val latest: SemVer) : UpdateState
    data class Downloading(val release: AppRelease) : UpdateState
    data class Installing(val release: AppRelease, val file: File) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** What the progress bar shows: bytes read, the length the server reported, and the asset's size as the fallback. */
private data class Download(val done: Long, val total: Long, val declared: Long = total)
