package com.phoneuse.vault

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.app.AppGraph
import com.phoneuse.app.FontSize
import com.phoneuse.app.ThemeMode
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.ButtonKind
import com.phoneuse.ui.theme.PlexSans
import com.phoneuse.ui.theme.PuButton
import com.phoneuse.ui.theme.PhoneUseTheme
import com.phoneuse.ui.theme.isDark
import com.phoneuse.ui.theme.pu

/**
 * The vault's secure one-time sheet: the user types a sign-in here (never on the screen the agent is working on), it
 * is stored sealed in the vault, and the agent goes on with `vault_fill`. The password field is a password field, so
 * nothing shows while it is typed, and nothing of it is ever read back by the model.
 */
class VaultPromptActivity : ComponentActivity() {
    private var saved = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val site = intent.getStringExtra(EXTRA_SITE).orEmpty()
        val username = intent.getStringExtra(EXTRA_USERNAME).orEmpty()
        setContent {
            val theme by AppGraph.themeMode.collectAsState()
            val fontSize by AppGraph.fontSize.collectAsState()
            PhoneUseTheme(isDark(theme ?: ThemeMode.SYSTEM), (fontSize ?: FontSize.DEFAULT).scale) {
                VaultPromptSheet(
                    initialSite = site,
                    initialUsername = username,
                    onSave = { s, u, p ->
                        AppGraph.vault.saveLogin(s, u, p, key = s)
                        saved = true
                        VaultPrompts.answer(true)
                        finish()
                    },
                    onDismiss = {
                        VaultPrompts.answer(false)
                        finish()
                    },
                )
            }
        }
    }

    override fun onDestroy() {
        // Closed any other way (back, the system): the agent must not wait for an answer that will not come.
        if (!saved) VaultPrompts.answer(false)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SITE = "site"
        const val EXTRA_USERNAME = "username"
    }
}

@Composable
private fun VaultPromptSheet(
    initialSite: String,
    initialUsername: String,
    onSave: (site: String, username: String, password: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = pu
    var site by remember { mutableStateOf(initialSite) }
    var username by remember { mutableStateOf(initialUsername) }
    var password by remember { mutableStateOf("") }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(c.surface)
                .clickable(enabled = false) {}
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(tr("Save this sign-in in the vault", "이 로그인을 금고에 저장할까요?"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text)
            Text(
                tr(
                    "Daisy keeps it sealed on this phone and fills it for you next time. It is not shown in the chat and not sent to any model.",
                    "데이지가 이 폰 안에 암호화해 두고 다음부터 대신 채워 넣어요. 대화나 모델에는 값이 보이지 않아요.",
                ),
                fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSub,
            )
            Field(tr("App or site", "앱·사이트"), site, { site = it }, KeyboardType.Text)
            Field(tr("ID", "아이디"), username, { username = it }, KeyboardType.Text)
            Field(tr("Password", "비밀번호"), password, { password = it }, KeyboardType.Password, secret = true)
            PuButton(
                tr("Save and fill", "저장하고 채우기"),
                { onSave(site.trim(), username.trim(), password) },
                kind = ButtonKind.PRIMARY,
                height = 46.dp,
                radius = 14.dp,
                fontSize = 15,
                enabled = password.isNotEmpty() && username.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(tr("Not now", "지금은 안 할게요"), color = c.text, fontSize = 14.sp) }
            }
            Spacer(Modifier.width(1.dp))
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, kind: KeyboardType, secret: Boolean = false) {
    val c = pu
    val shape = RoundedCornerShape(14.dp)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 12.sp, color = c.textSub)
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 46.dp)
                .clip(shape)
                .background(c.sunken)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value,
                onChange,
                singleLine = true,
                visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = kind, autoCorrectEnabled = false),
                textStyle = TextStyle(fontFamily = PlexSans, fontSize = 15.sp, color = c.text),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
