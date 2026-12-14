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
import android.os.Build
import android.text.InputType
import android.view.View
import android.view.ViewStructure
import android.view.autofill.AutofillManager
import android.widget.EditText
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView

@Composable
fun LoginScreen(account: Account, onDone: () -> Unit) {
    val p = LocalPalette.current
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val ready = !busy && email.isNotBlank() && password.isNotEmpty()
    Box(Modifier.fillMaxSize().background(p.background), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 380.dp).padding(Space.xxl), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Sign in", style = MaterialTheme.typography.headlineSmall)
            SiteLoginField(email, { email = it }, "Email", password = false)
            SiteLoginField(password, { password = it }, "Password", password = true)
            error?.let { Text(it, color = p.error, style = MaterialTheme.typography.bodySmall) }
            Box(
                Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(Radius.md)).background(if (ready) p.accent else p.surface3)
                    .clickable(enabled = ready) {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                account.login(email.trim(), password)
                                // Ends the autofill session as a successful login, so password managers offer to save the pair.
                                if (Build.VERSION.SDK_INT >= 26) context.getSystemService(AutofillManager::class.java)?.commit()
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

/** The website the account lives on; www.lespompeurs.com redirects here and shares the accounts. */
private const val SITE_DOMAIN = "www.theblowers.com"

/** A plain EditText so the field can tell autofill services it belongs to the website's login form. */
private class SiteField(context: android.content.Context) : EditText(context) {
    override fun onProvideAutofillStructure(structure: ViewStructure, flags: Int) {
        super.onProvideAutofillStructure(structure, flags)
        if (Build.VERSION.SDK_INT >= 26) structure.setWebDomain(SITE_DOMAIN)
    }
}

@Composable
private fun SiteLoginField(value: String, onValue: (String) -> Unit, label: String, password: Boolean) {
    val p = LocalPalette.current
    val latest = androidx.compose.runtime.rememberUpdatedState(onValue)
    AndroidView(
        factory = { ctx ->
            SiteField(ctx).apply {
                hint = label
                contentDescription = label
                isSingleLine = true
                background = null
                textSize = 16f
                inputType = InputType.TYPE_CLASS_TEXT or if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                if (Build.VERSION.SDK_INT >= 26) {
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
                    if (password) setAutofillHints(View.AUTOFILL_HINT_PASSWORD) else setAutofillHints(View.AUTOFILL_HINT_USERNAME, View.AUTOFILL_HINT_EMAIL_ADDRESS)
                }
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) = latest.value(s.toString())
                })
            }
        },
        update = { v ->
            if (v.text.toString() != value) v.setText(value)
            v.setTextColor(p.text.toArgb())
            v.setHintTextColor(p.textSecondary.toArgb())
        },
        modifier = Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(Radius.md)).background(p.surface3).padding(horizontal = Space.md),
    )
}