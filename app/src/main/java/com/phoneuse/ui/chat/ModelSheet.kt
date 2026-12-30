package com.phoneuse.ui.chat

import com.phoneuse.i18n.tr
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.app.MODEL_PRESETS
import com.phoneuse.app.ModelCatalog
import com.phoneuse.app.ReasoningEffort
import com.phoneuse.app.SettingsStore
import com.phoneuse.auth.PlanConfig
import com.phoneuse.ui.theme.ButtonKind
import com.phoneuse.ui.theme.PlexMono
import com.phoneuse.ui.theme.PuButton
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.PuRadio
import com.phoneuse.ui.theme.PuSwitch
import com.phoneuse.ui.theme.pu

/** The six steps of Settings "추론 강도", lowest (no thinking at all) first. */
val EFFORT_OPTIONS get() = listOf(
    ReasoningEffort.NONE to tr("Off", "끄기"),
    ReasoningEffort.LOW to tr("Low", "낮음"),
    ReasoningEffort.MIDDLE to tr("Medium", "보통"),
    ReasoningEffort.HIGH to tr("High", "높음"),
    ReasoningEffort.EXTRA_HIGH to tr("Extra high", "매우 높음"),
    ReasoningEffort.MAX to tr("Max", "최대"),
)

/** What each step is for, under its name in the picker. */
fun effortHint(effort: ReasoningEffort): String = when (effort) {
    ReasoningEffort.NONE -> tr("Reasoning off · fastest reply", "추론 끔 · 가장 빠른 응답")
    ReasoningEffort.LOW -> tr("Little reasoning · short, familiar tasks", "짧게 생각 · 짧고 익숙한 작업")
    ReasoningEffort.MIDDLE -> tr("Balanced speed and care", "속도와 꼼꼼함의 균형")
    ReasoningEffort.HIGH -> tr("Thinks longer on complicated screens", "복잡한 화면에서 더 오래 생각해요")
    ReasoningEffort.EXTRA_HIGH -> tr("Slower · for tasks that keep going astray", "느려요 · 자꾸 헤매는 작업에")
    ReasoningEffort.MAX -> tr("Slowest · the hardest thinking", "가장 느려요 · 가장 깊게 생각해요")
}

/** The effort name for a row or a settings value. */
fun effortLabel(effort: ReasoningEffort): String = EFFORT_OPTIONS.firstOrNull { it.first == effort }?.second ?: effort.wire

/**
 * Settings "추론 강도" on its own: the five steps, no model list above them. Each row says what the step costs and
 * buys, because the names alone ("매우 높음" against "최대") do not.
 */
@Composable
fun EffortContent(effort: ReasoningEffort, onEffort: (ReasoningEffort) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.verticalScroll(rememberScrollState())) {
        EffortRows(effort, onEffort, title = true)
    }
}

/** The five steps as rows; [title] off when a sheet (the model sheet) already names them above. */
@Composable
fun EffortRows(effort: ReasoningEffort, onEffort: (ReasoningEffort) -> Unit, modifier: Modifier = Modifier, title: Boolean = true) {
    val c = pu
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title) Text(REASONING_EFFORT_LABEL, Modifier.padding(start = 4.dp, top = 4.dp, bottom = 6.dp), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text)
        for ((step, label) in EFFORT_OPTIONS) {
            val on = step == effort
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (on) c.accentSoft else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onEffort(step) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PuRadio(on)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(label, fontSize = 15.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal, color = c.text, maxLines = 1)
                    Text(effortHint(step), fontSize = 12.5.sp, color = c.textSub, maxLines = 1)
                }
            }
        }
        Text(
            tr(
                "Higher thinks longer before acting and costs more. If complex tasks keep going astray, turn it up.",
                "높을수록 행동 전에 더 오래 생각하고 사용량을 더 써요. 복잡한 작업이 자꾸 헤매면 올려 보세요.",
            ),
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            color = c.textSub,
        )
    }
}

/** Settings' "추론 강도" sheet: only the five steps. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EffortSheet(effort: ReasoningEffort, onEffort: (ReasoningEffort) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        containerColor = pu.surface,
        scrimColor = pu.scrim,
        dragHandle = {
            Box(Modifier.padding(top = 12.dp, bottom = 10.dp).size(40.dp, 5.dp).clip(RoundedCornerShape(3.dp)).background(pu.line))
        },
    ) {
        EffortContent(effort, onEffort, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 28.dp))
    }
}

/** v0.0.88: the fast screen-control models the picker keeps at the top (gpt-6-luna, vision + tool calls measured PASS). */
val FAST_SCREEN_MODELS = listOf("gpt-6-luna")

/**
 * v0.0.94: the reasoning effort recommended for a model. gpt-6-luna — the fast screen-control pick — tapped the wrong
 * keys at 추론 끄기 in the v0.0.93 device run, so its recommended level is 낮음 (low): a little thought before each
 * tap. Picking the model while the effort is still 끄기 moves to it (see MainActivity's onModel); another level the
 * user chose is left alone.
 */
fun recommendedEffortFor(model: String): ReasoningEffort? =
    if (model.trim().lowercase() in FAST_SCREEN_MODELS) ReasoningEffort.LOW else null

/** The names of these two settings, shared by this sheet and Settings so the two screens cannot drift apart. */
val FAST_MODE_LABEL get() = tr("Fast mode", "빠른 모드")
val REASONING_EFFORT_LABEL get() = tr("Reasoning effort", "추론 강도")

/**
 * What the model list offers for the chosen provider: [presets] first, then the ids its own models endpoint
 * [listed] for the user's key ([listError] when that failed), whether fast mode applies, and whether requests use
 * the signed-in ChatGPT plan ([planUsage]).
 */
data class ModelChoices(
    val presets: List<String> = MODEL_PRESETS,
    val listed: List<String> = emptyList(),
    val defaultModel: String = SettingsStore.DEFAULT_MODEL,
    val fastSupported: Boolean = true,
    val listError: String? = null,
    val planUsage: Boolean = false,
    /** Whether "자동" (follow the newest of the default's family) applies; an OpenAI-compatible server has no default. */
    val autoSupported: Boolean = true,
)

/** The ModelSheet board: model presets + custom id, fast mode, reasoning effort. Changes apply at once. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSheet(
    model: String,
    fast: Boolean,
    effort: ReasoningEffort,
    onModel: (String) -> Unit,
    onFast: (Boolean) -> Unit,
    onEffort: (ReasoningEffort) -> Unit,
    onDismiss: () -> Unit,
    choices: ModelChoices = ModelChoices(),
    auto: Boolean = false,
    onAuto: (() -> Unit)? = null,
    showEffort: Boolean = true,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        containerColor = pu.surface,
        scrimColor = pu.scrim,
        dragHandle = {
            Box(Modifier.padding(top = 12.dp, bottom = 10.dp).size(40.dp, 5.dp).clip(RoundedCornerShape(3.dp)).background(pu.line))
        },
    ) {
        ModelSettingsContent(model, fast, effort, onModel, onFast, onEffort, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 28.dp), choices, auto, onAuto, showEffort)
    }
}

@Composable
fun ModelSettingsContent(
    model: String,
    fast: Boolean,
    effort: ReasoningEffort,
    onModel: (String) -> Unit,
    onFast: (Boolean) -> Unit,
    onEffort: (ReasoningEffort) -> Unit,
    modifier: Modifier = Modifier,
    choices: ModelChoices = ModelChoices(),
    auto: Boolean = false,
    onAuto: (() -> Unit)? = null,
    /** Settings' 모델 선택 leaves effort out: it has its own sheet, so the list is not buried under it. */
    showEffort: Boolean = true,
) {
    val c = pu
    val context = LocalContext.current
    val everyId = (choices.presets + choices.listed).distinct()
    // The newest generation of each family; the search box reaches everything else the provider still serves.
    // v0.0.88 ("데이지에 화면 조작 쓸만한 모델로 추가해줘 솔은 좀 느리다"): gpt-6-luna was hidden by that filter (it is
    // the same "gpt" family as the newer gpt-6.2-sol). It measured PASS on screen vision + tool calls on APIMaster
    // #275 (2026-12-25: $0.028/$0.141 per 1M, 1.4-3.1 s, exact tap coordinates), so it stays at the top as the fast
    // screen-control pick.
    // v0.1.01, the owner's "오픈 칩에서 연결가능한 모델 다 연결해줘": the server's own presets stay at the top in
    // their order (OpenCheap's verified picks: gpt-6.1-terra, gpt-6.3-astra, …) even when a newer generation of the
    // same family exists, then the fast screen-control pick, then the newest of each family. The search box reaches
    // every id the server lists (OpenCheap: all 753).
    val pinned = choices.presets.filter { it in everyId }
    val all = (pinned + FAST_SCREEN_MODELS.filter { it in everyId } + ModelCatalog.latest(everyId, keep = model).filter { it !in FAST_SCREEN_MODELS }).distinct()
    var query by remember { mutableStateOf("") }
    // What is typed searches every id the provider serves, not only the newest ones shown: an older generation is
    // still pickable by name (see ModelCatalog).
    val typed = query.trim()
    val known = if (typed.isBlank()) all else everyId.filter {
        it.contains(typed, ignoreCase = true) || modelDisplayName(it).contains(typed, ignoreCase = true)
    }
    var custom by remember { mutableStateOf(false) }
    var customText by remember { mutableStateOf(if (model in everyId) "" else model) }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("Model", "모델"), Modifier.padding(start = 4.dp, bottom = 6.dp), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text)
        if (choices.planUsage) {
            Text(
                tr("Using ChatGPT plan · Manage usage", "ChatGPT 요금제 사용 중 · 사용량 관리"),
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PlanConfig.MANAGE_USAGE_URL))) }
                    }
                    .padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 8.dp),
                fontSize = 12.5.sp,
                color = c.textSub,
                textDecoration = TextDecoration.Underline,
            )
        }
        // v0.0.77, the owner: "위에 데이지 누르면 추론수준도 설정가능하게 만들어줘". The five steps sit at the very top of
        // this sheet, one tap each, so the reasoning level is changed from the top pill without scrolling past the
        // model list. The detailed explanations stay below the list (EffortRows).
        if (showEffort) {
            Text(
                REASONING_EFFORT_LABEL,
                Modifier.padding(start = 4.dp, top = 6.dp),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textSub,
            )
            EffortSegmented(effort, onEffort, Modifier.padding(top = 6.dp, bottom = 2.dp))
            Text(
                effortLabel(effort) + " · " + effortHint(effort) +
                    (recommendedEffortFor(model)?.takeIf { it != effort }?.let { " · " + tr("recommended: ", "이 모델 추천: ") + effortLabel(it) } ?: ""),
                Modifier.padding(start = 4.dp, bottom = 4.dp),
                fontSize = 12.5.sp,
                color = c.textSub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ModelSearch(query, onChange = { query = it })
        if (query.isNotBlank() && known.isEmpty()) {
            Text(
                tr("No model matches \"$query\"", "\"$query\"와 맞는 모델이 없어요"),
                Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                fontSize = 13.sp,
                color = c.textSub,
            )
        }
        // "자동": follows the newest of the default's family; any row below pins that model, today's newest too.
        if (onAuto != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (auto) c.accentSoft else Color.Transparent)
                    .selectable(selected = auto, role = Role.RadioButton) { onAuto(); custom = false }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PuRadio(auto)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        tr("Auto · based on your account", "자동 · 계정에 맞춰 선택"),
                        fontSize = 15.sp,
                        fontWeight = if (auto) FontWeight.Medium else FontWeight.Normal,
                        color = c.text,
                        maxLines = 1,
                    )
                    Text(tr("Now: ", "지금: ") + modelDisplayName(choices.defaultModel), fontSize = 12.5.sp, color = c.textSub, maxLines = 1)
                }
            }
        }
        // A blank model (an OpenAI-compatible server before one is picked) is no row of its own.
        val options = if (model in known || model.isBlank()) known else known + model
        for (id in options) {
            val on = id == model && !(onAuto != null && auto)
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (on) c.accentSoft else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onModel(id); custom = false }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PuRadio(on)
                Spacer(Modifier.width(12.dp))
                Text(
                    modelDisplayName(id),
                    Modifier.weight(1f),
                    fontSize = 15.sp,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    color = c.text,
                    maxLines = 1,
                )
                if (id in FAST_SCREEN_MODELS) {
                    Text(
                        tr("Fast screen control", "빠른 화면조작 추천"),
                        Modifier
                            .padding(end = 6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(c.lavenderSoft)
                            .border(1.dp, c.lavenderBorder, RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.lavender,
                    )
                }
                if (onAuto == null && id == choices.defaultModel) {
                    Text(
                        tr("Default", "기본"),
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(c.surface)
                            .border(1.dp, c.accentBorder, RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.accentText,
                    )
                }
            }
        }
        if (!custom) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button) { custom = true }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(PuIcons.Plus, null, tint = c.text2, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text(tr("Enter manually", "직접 입력"), fontSize = 15.sp, color = c.text2)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val save = {
                    if (customText.isNotBlank()) {
                        onModel(customText.trim())
                        custom = false
                    }
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, c.inputBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (customText.isEmpty()) {
                        val example = choices.defaultModel.ifBlank { null }
                        Text(if (example != null) tr("Model ID (e.g. $example)", "모델 ID (예: $example)") else tr("Model ID", "모델 ID"), fontSize = 14.sp, color = c.textSub)
                    }
                    BasicTextField(
                        customText,
                        { customText = it },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = PlexMono, fontSize = 14.sp, color = c.text),
                        cursorBrush = SolidColor(c.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { save() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                PuButton(tr("Save", "저장"), save, height = 44.dp, radius = 12.dp, enabled = customText.isNotBlank(), kind = ButtonKind.PRIMARY, fontSize = 14)
            }
        }

        choices.listError?.let { Text(it, Modifier.padding(horizontal = 14.dp), fontSize = 12.5.sp, color = c.textSub) }

        Box(Modifier.padding(horizontal = 4.dp, vertical = 10.dp).fillMaxWidth().height(1.dp).background(c.lineSoft))

        // Fast mode is OpenAI's priority tier; other providers have none.
        if (choices.fastSupported) Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(c.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(PuIcons.Bolt, null, tint = c.text, modifier = Modifier.size(16.dp))
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(FAST_MODE_LABEL, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.text)
                Text(tr("About 1.5x faster · uses your plan or credits faster", "약 1.5배 빠르게 · 요금제나 크레딧을 더 빨리 써요"), fontSize = 12.5.sp, color = c.textSub)
            }
            PuSwitch(fast, onFast, FAST_MODE_LABEL, width = 52.dp, height = 32.dp)
        }

        if (showEffort) {
            Text(REASONING_EFFORT_LABEL, Modifier.padding(start = 4.dp, top = 14.dp, bottom = 2.dp), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.text)
            EffortRows(effort, onEffort, title = false)
        }
    }
}

/**
 * The five reasoning steps as one row of equal segments (v0.0.77): short Korean labels sized to fit a phone width
 * without wrapping ("매우 높음" is four syllables against five segments). One tap selects, the same [onEffort] as the
 * detailed rows and Settings' 추론 강도.
 */
@Composable
fun EffortSegmented(effort: ReasoningEffort, onEffort: (ReasoningEffort) -> Unit, modifier: Modifier = Modifier) {
    val c = pu
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.segmentBg)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for ((step, label) in EFFORT_OPTIONS) {
            val on = step == effort
            Box(
                Modifier
                    .weight(1f)
                    .height(38.dp)
                    .then(if (on) Modifier.shadow(3.dp, RoundedCornerShape(11.dp), ambientColor = c.text.copy(alpha = 0.10f), spotColor = c.text.copy(alpha = 0.12f)) else Modifier)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (on) c.segmentOn else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onEffort(step) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label.replace(" ", ""),
                    fontSize = 11.sp,
                    maxLines = 1,
                    softWrap = false,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) c.text else c.text2,
                )
            }
        }
    }
}

/** The search box at the top of the model list: the newest ids are short, the rest is one word away. */
@Composable
private fun ModelSearch(query: String, onChange: (String) -> Unit) {
    val c = pu
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .height(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, c.inputBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PuIcons.Search, null, tint = c.textSub, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) Text(tr("Search models", "모델 이름 검색"), fontSize = 14.sp, color = c.textSub)
            BasicTextField(
                query,
                onChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 14.sp, color = c.text),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                PuIcons.Close,
                tr("Clear", "지우기"),
                tint = c.textSub,
                modifier = Modifier.size(18.dp).clip(RoundedCornerShape(9.dp)).clickable(role = Role.Button) { onChange("") },
            )
        }
    }
}
