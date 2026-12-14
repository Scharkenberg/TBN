package tbn.feature.account

import tbn.design.Space
import tbn.design.Radius
import tbn.core.friendly
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import tbn.core.Account
import tbn.design.CompactField
import tbn.design.LocalPalette

@Composable
fun LoginScreen(account: Account, onDone: () -> Unit) {
    val p = LocalPalette.current
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val ready = !busy && email.isNotBlank() && password.isNotEmpty()
    Box(Modifier.fillMaxSize().background(p.background), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 380.dp).padding(Space.xxl), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Sign in", style = MaterialTheme.typography.headlineSmall)
            CompactField(email, { email = it }, "Email", Modifier.fillMaxWidth(), leading = Icons.Rounded.Mail, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            CompactField(password, { password = it }, "Password", Modifier.fillMaxWidth(), leading = Icons.Rounded.Lock, password = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            error?.let { Text(it, color = p.error, style = MaterialTheme.typography.bodySmall) }
            Box(
                Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(Radius.md)).background(if (ready) p.accent else p.surface3)
                    .clickable(enabled = ready) {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                account.login(email.trim(), password)
                                onDone()
                            } catch (e: Exception) {
                                error = e.friendly()
                            }
                            busy = false
                        }
                    },
                contentAlignment = Alignment.Center,
            ) { Text(if (busy) "Signing in…" else "Sign in", style = MaterialTheme.typography.labelLarge, color = if (ready) p.onAccent else p.textSecondary) }
        }
    }
}
