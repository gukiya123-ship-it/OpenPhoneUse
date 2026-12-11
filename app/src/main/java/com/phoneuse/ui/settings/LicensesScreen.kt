package com.phoneuse.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.R
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.MonoStyle
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "오픈소스 라이선스" (Settings → 정보): the libraries bundled in this build, grouped into sections with a line
 * saying what each group is there for, and one library's full licence text behind a tap. The list comes from
 * `res/raw/aboutlibraries.json`, which the build writes from the real dependencies, so no entry is typed in by hand.
 */
@Composable
internal fun LicensesPage(onBack: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    // null while loading; an empty file also lands here.
    var notices by remember { mutableStateOf<LicenseNotices?>(null) }
    LaunchedEffect(Unit) {
        notices = withContext(Dispatchers.IO) {
            try {
                Licenses.parse(context.resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() })
            } catch (e: Exception) {
                LicenseNotices(emptyList(), emptyList())
            }
        }
    }
    val loaded = notices
    val browser = remember(loaded) { LicenseBrowser(loaded ?: LicenseNotices(emptyList(), emptyList())) }
    // The browser is plain state (and unit tested); this counter redraws the page when it changes screen.
    var revision by remember { mutableIntStateOf(0) }
    val opened = remember(revision, browser) { browser.opened }
    val closeDetail = {
        if (browser.back()) revision++
    }

    // Back goes one step: the licence text closes first, then the page (SettingsScreen's own handler).
    BackHandler(enabled = opened != null, onBack = closeDetail)

    if (opened != null) {
        LicenseDetail(opened, loaded ?: LicenseNotices(emptyList(), emptyList()), closeDetail, modifier)
    } else {
        LicenseList(loaded, onOpen = { library -> browser.open(library); revision++ }, onBack = onBack, modifier = modifier)
    }
}

@Composable
private fun LicenseList(notices: LicenseNotices?, onOpen: (LicensedLibrary) -> Unit, onBack: () -> Unit, modifier: Modifier) {
    val c = pu
    Column(modifier.fillMaxSize().background(c.bg)) {
        PageHeader(tr("Open-source licenses", "오픈소스 라이선스"), onBack)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        ) {
            Text(
                tr(
                    "OpenPhoneUse's own code is under the MIT License. This build also bundles the libraries below, " +
                        "each under its own license. They are read from the build itself, so the list is exactly what " +
                        "is in the app — and a library opens its full licence text when tapped.",
                    "OpenPhoneUse의 코드는 MIT 라이선스예요. 이 앱에는 아래 라이브러리도 들어 있고, 각자의 라이선스를 따라요. " +
                        "목록은 빌드에서 그대로 읽어 와서 앱에 실제로 들어 있는 것만 나오고, 항목을 누르면 라이선스 전문이 열려요.",
                ),
                Modifier.padding(horizontal = 6.dp, vertical = 4.dp), fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub,
            )
            if (notices == null) return@Column
            if (notices.libraries.isEmpty()) {
                Text(tr("Couldn't load the list.", "목록을 불러오지 못했어요."), Modifier.padding(6.dp), fontSize = 14.sp, color = c.textSub)
                return@Column
            }
            Text(
                tr("${notices.libraries.size} libraries · ${notices.sections.size} sections", "라이브러리 ${notices.libraries.size}개 · ${notices.sections.size}묶음"),
                Modifier.padding(start = 6.dp, top = 8.dp, bottom = 2.dp),
                fontSize = 12.sp,
                color = c.textSub,
            )
            for (section in notices.sections) {
                SectionTitle(categoryTitle(section.category), "${section.libraries.size}")
                Text(
                    categoryNote(section.category),
                    Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = c.textSub,
                )
                LicenseGroup {
                    section.libraries.forEachIndexed { i, lib -> LibraryRow(lib, notices.licenseLabel(lib), first = i == 0, onClick = { onOpen(lib) }) }
                }
            }
        }
    }
}

@Composable
private fun LicenseDetail(lib: LicensedLibrary, notices: LicenseNotices, onBack: () -> Unit, modifier: Modifier) {
    val c = pu
    val uri = LocalUriHandler.current
    Column(modifier.fillMaxSize().background(c.bg)) {
        PageHeader(lib.name, onBack, subtitle = lib.meta { id -> id })
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        ) {
            LicenseGroup {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(lib.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                    Text(
                        lib.meta { id -> id },
                        Modifier.padding(top = 2.dp),
                        style = MonoStyle,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = c.textSub,
                    )
                    if (lib.author.isNotEmpty()) {
                        Text(tr("By ${lib.author}", "${lib.author} 만듦"), Modifier.padding(top = 4.dp), fontSize = 12.sp, color = c.textSub)
                    }
                    Text(lib.uniqueId, Modifier.padding(top = 4.dp), style = MonoStyle, fontSize = 11.sp, color = c.textSub)
                }
            }
            if (notices.textsFor(lib).isEmpty()) {
                Text(
                    tr("This library's license file carries no text.", "이 라이브러리의 라이선스 파일에는 전문이 들어 있지 않아요."),
                    Modifier.padding(6.dp).padding(top = 14.dp),
                    fontSize = 13.sp,
                    color = c.textSub,
                )
            }
            for (license in notices.textsFor(lib)) {
                SectionTitle(license.name, license.id)
                LicenseGroup {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        if (license.url.isNotEmpty()) {
                            Text(
                                license.url,
                                Modifier.clickable(role = Role.Button) { runCatching { uri.openUri(license.url) } },
                                fontSize = 12.sp,
                                color = c.accent,
                            )
                        }
                        if (license.text.isNotEmpty()) {
                            SelectionContainer {
                                Text(
                                    license.text,
                                    Modifier.padding(top = 8.dp),
                                    style = MonoStyle,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    color = c.textSub,
                                )
                            }
                        } else {
                            Text(
                                tr(
                                    "The full text of this license is at the address above.",
                                    "이 라이선스의 전문은 위 주소에 있어요.",
                                ),
                                Modifier.padding(top = 8.dp),
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                color = c.textSub,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PageHeader(title: String, onBack: () -> Unit, subtitle: String = "") {
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(start = 6.dp, end = 6.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(PuIcons.Back, tr("Back", "뒤로"), onBack)
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = pu.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, style = MonoStyle, fontSize = 11.sp, color = pu.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(44.dp))
    }
}

@Composable
private fun SectionTitle(title: String, note: String) {
    Row(
        Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 18.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = pu.textSub)
        Text(note, style = MonoStyle, fontSize = 11.sp, color = pu.textSub)
    }
}

/** One library: its name and version on the first line, its licences under them, and a chevron that says tap. */
@Composable
private fun LibraryRow(lib: LicensedLibrary, licenses: String, first: Boolean, onClick: () -> Unit) {
    val c = pu
    LicenseDivider(first)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(lib.name, Modifier.weight(1f, fill = false), fontSize = 15.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (lib.version.isNotEmpty()) Text("  " + lib.version, style = MonoStyle, fontSize = 12.5.sp, color = c.textSub)
            }
            Text(
                listOf(licenses, lib.author).filter { it.isNotEmpty() }.joinToString(" • "),
                Modifier.padding(top = 1.dp),
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                color = c.textSub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(PuIcons.ChevronRight, contentDescription = null, tint = c.textSub, modifier = Modifier.padding(start = 6.dp).width(16.dp).height(16.dp))
    }
}

// Same look as the Settings groups, which are private to that file.
@Composable
private fun LicenseGroup(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(pu.surface).border(1.dp, pu.line, shape), content = content)
}

@Composable
private fun LicenseDivider(first: Boolean) {
    if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(pu.lineSoft))
}

/** The heading of one group: what its libraries are for, in one line. */
private fun categoryTitle(category: LicenseCategory): String = when (category) {
    LicenseCategory.ANDROID -> tr("Android · Jetpack", "Android · Jetpack")
    LicenseCategory.KOTLIN -> tr("Kotlin · coroutines", "Kotlin · 코루틴")
    LicenseCategory.AI_NETWORK -> tr("AI SDK · network · JSON", "AI SDK · 네트워크")
    LicenseCategory.GOOGLE_PLAY -> tr("Google Play services", "Google Play 서비스")
    LicenseCategory.MAP -> tr("Maps (OpenStreetMap)", "지도 (OpenStreetMap)")
    LicenseCategory.OTHER -> tr("Other libraries", "그 밖의 라이브러리")
}

/** Why that group is in the app: the same sentence the section shows under its heading. */
private fun categoryNote(category: LicenseCategory): String = when (category) {
    LicenseCategory.ANDROID -> tr(
        "The Android and Jetpack libraries the app is built with: screens (Compose), moving between them, lifecycle, " +
            "storage, background work and the home-screen widgets.",
        "화면(Compose)·화면 전환·생명주기·저장소·백그라운드 작업·홈 화면 위젯까지, 앱이 화면을 그리고 상태를 다루는 데 쓰는 Android 공식 라이브러리예요.",
    )
    LicenseCategory.KOTLIN -> tr(
        "Kotlin's own runtime, plus coroutines and serialization: they let the app wait for the network without " +
            "freezing the screen, and keep what it saves on the phone in a fixed shape.",
        "앱이 Kotlin으로 쓰여 있어 함께 들어가는 표준 라이브러리와, 네트워크를 기다리는 동안 화면이 멈추지 않게 해 주는 코루틴·직렬화 라이브러리예요.",
    )
    LicenseCategory.AI_NETWORK -> tr(
        "The AI SDK that calls the model picked in Settings, and the HTTPS and JSON stack it stands on.",
        "설정에서 고른 AI 모델을 부르는 SDK와, 그 아래에서 HTTPS 요청과 JSON 변환을 맡는 라이브러리예요.",
    )
    LicenseCategory.GOOGLE_PLAY -> tr(
        "Google Play services: place routines (geofences) use its location API on phones that have it.",
        "구글 플레이 서비스예요. 플레이 서비스가 있는 폰에서 장소 루틴(지오펜스)이 위치 API로 써요.",
    )
    LicenseCategory.MAP -> tr(
        "The OpenStreetMap library that draws the map where the app shows one.",
        "앱에서 지도를 보여 줄 때 쓰는 OpenStreetMap 기반 지도 라이브러리예요.",
    )
    LicenseCategory.OTHER -> tr(
        "Small helpers that came along with the libraries above: annotations and utilities.",
        "위 라이브러리를 따라 함께 들어온 작은 도우미들이에요(애노테이션·유틸리티).",
    )
}
