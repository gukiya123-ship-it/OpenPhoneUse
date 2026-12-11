package com.phoneuse.ui.accessibility

import android.content.Context
import java.lang.ref.WeakReference
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.phoneuse.ui.settings.PermissionKey
import com.phoneuse.ui.settings.Permissions
import com.phoneuse.ui.theme.ButtonKind
import com.phoneuse.ui.theme.PuButton
import com.phoneuse.ui.theme.pu

/**
 * The app's one way from a tap to the system accessibility screen.
 *
 * Every "turn on accessibility" tap (the permissions list, Daisy's hub, the floating button's guide, the voice
 * sheet's banner) runs into [intercept] first: with no agreement to [AccessibilityDisclosure] on record it shows
 * the disclosure instead, and only the agree button in that disclosure opens the settings. The disclosure is drawn
 * once per app by [AccessibilityDisclosureHost], wherever the tap came from.
 */
object AccessibilityRequest {
    var visible by mutableStateOf(false)
        private set

    private var app: Context? = null
    // The screen that asked, so the settings open over it (a tap in an activity goes on in that activity): held
    // weakly, since it may be gone by the time the answer comes.
    private var origin: WeakReference<Context>? = null

    /** True when the tap was taken over by the disclosure; the caller must not open anything itself. */
    fun intercept(context: Context): Boolean =
        when (AccessibilityGate.step(AccessibilityConsent.agreed(context))) {
            AccessibilityStep.OPEN_SETTINGS -> false
            AccessibilityStep.SHOW_DISCLOSURE -> {
                app = context.applicationContext
                origin = WeakReference(context)
                visible = true
                true
            }
        }

    /** "About accessibility" in the permissions list: the same notice, again, without needing a tap first. */
    fun review(context: Context) {
        app = context.applicationContext
        origin = WeakReference(context)
        visible = true
    }

    /** The agree button: record the answer, then open the system screen the notice promised. */
    fun agree() {
        val context = origin?.get() ?: app ?: return
        AccessibilityConsent.agree(context)
        visible = false
        Permissions.openSystem(context, PermissionKey.ACCESSIBILITY)
    }

    fun cancel() {
        visible = false
    }
}

/** Draws the disclosure when [AccessibilityRequest] asked for it. One per composition, at the app's root. */
@Composable
fun AccessibilityDisclosureHost() {
    if (AccessibilityRequest.visible) {
        AccessibilityDisclosureDialog(
            onAgree = { AccessibilityRequest.agree() },
            onCancel = { AccessibilityRequest.cancel() },
        )
    }
}

/** The disclosure as a dialog over the whole screen. */
@Composable
fun AccessibilityDisclosureDialog(onAgree: () -> Unit, onCancel: () -> Unit) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
            AccessibilityDisclosurePanel(onAgree = onAgree, onCancel = onCancel)
        }
    }
}

/**
 * The disclosure itself: the five policy points, then the explicit answer. Nothing is pre-selected, so the only
 * ways out are the agree button and Cancel.
 */
@Composable
fun AccessibilityDisclosurePanel(onAgree: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val c = pu
    Column(
        modifier
            .widthIn(max = 520.dp)
            .fillMaxWidth()
            .heightIn(max = 560.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(c.surface)
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            AccessibilityDisclosure.title(),
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = c.text,
        )
        Text(
            AccessibilityDisclosure.intro(),
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = c.text2,
        )
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            for (section in AccessibilityDisclosure.sections()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        section.title,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.text,
                    )
                    Text(
                        section.body,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = c.text2,
                    )
                }
            }
        }
        Text(
            AccessibilityDisclosure.footer(),
            Modifier.padding(top = 2.dp),
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            color = c.textSub,
        )
        PuButton(
            AccessibilityDisclosure.agreeLabel(),
            onAgree,
            Modifier.fillMaxWidth().padding(top = 2.dp),
            kind = ButtonKind.PRIMARY,
            fontSize = 15,
            maxLines = 2,
        )
        TextButton(
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(AccessibilityDisclosure.cancelLabel(), fontSize = 14.sp, color = c.textSub) }
    }
}

/**
 * The disclosure over another full-screen sheet (the voice assistant's own window), where a Compose
 * [Dialog] would have no activity to attach to: a scrim and the same panel, inside that sheet's box.
 */
@Composable
fun AccessibilityDisclosureOverlay(onAgree: () -> Unit, onCancel: () -> Unit) {
    val c = pu
    Box(
        Modifier
            .fillMaxSize()
            .background(c.scrim)
            // The scrim swallows taps instead of closing the notice by accident.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        AccessibilityDisclosurePanel(
            onAgree = onAgree,
            onCancel = onCancel,
            modifier = Modifier.padding(16.dp),
        )
    }
}
