package tbn.feature.account

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.view.View
import android.view.ViewStructure
import android.view.autofill.AutofillManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tbn.core.Account
import tbn.core.friendly
import tbn.design.Hairline
import tbn.design.LocalPalette
import tbn.design.Radius
import tbn.design.Space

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
    fun submit() {
        if (!ready) return
        busy = true
        error = null
        scope.launch {
            try {
                account.login(email.trim(), password)
                // Ends the autofill session as a successful sign-in, so password managers offer to save the pair.
                if (Build.VERSION.SDK_INT >= 26) context.getSystemService(AutofillManager::class.java)?.commit()
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.friendly()
            } finally {
                busy = false
            }
        }
    }
    Box(Modifier.fillMaxSize().background(p.background).imePadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 380.dp).padding(Space.xxl), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Sign in", style = MaterialTheme.typography.headlineSmall)
            SiteLoginField({ email = it }, "Email", password = false) {}
            SiteLoginField({ password = it }, "Password", password = true, ::submit)
            error?.let { Text(it, color = p.error, style = MaterialTheme.typography.bodySmall) }
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.md)).background(if (ready) p.accent else p.surface3)
                    .clickable(enabled = ready, role = Role.Button, onClick = ::submit),
                contentAlignment = Alignment.Center,
            ) { Text(if (busy) "Signing in" else "Sign in", style = MaterialTheme.typography.labelLarge, color = if (ready) p.onAccent else p.textSecondary) }
        }
    }
}

/** The website the account lives on; www.lespompeurs.com redirects here and shares the accounts. */
private const val SITE_DOMAIN = "www.theblowers.com"

/** A plain EditText so the field can tell autofill services it belongs to the website's sign-in form. */
private class SiteField(context: Context) : EditText(context) {
    override fun onProvideAutofillStructure(structure: ViewStructure, flags: Int) {
        super.onProvideAutofillStructure(structure, flags)
        if (Build.VERSION.SDK_INT >= 26) structure.setWebDomain(SITE_DOMAIN)
    }
}

@Composable
private fun SiteLoginField(onValue: (String) -> Unit, label: String, password: Boolean, onDone: () -> Unit) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    val latest = rememberUpdatedState(onValue)
    val done = rememberUpdatedState(onDone)
    AndroidView(
        factory = { ctx ->
            SiteField(ctx).apply {
                hint = label
                isSingleLine = true
                textSize = 15f
                inputType = InputType.TYPE_CLASS_TEXT or if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                imeOptions = if (password) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
                setOnEditorActionListener { _, action, _ ->
                    if (action == EditorInfo.IME_ACTION_DONE) done.value()
                    false
                }
                if (Build.VERSION.SDK_INT >= 26) {
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
                    if (password) setAutofillHints(View.AUTOFILL_HINT_PASSWORD) else setAutofillHints(View.AUTOFILL_HINT_USERNAME, View.AUTOFILL_HINT_EMAIL_ADDRESS)
                }
                doAfterTextChanged { latest.value(it.toString()) }
            }
        },
        update = { v ->
            with(density) {
                v.background = GradientDrawable().apply {
                    cornerRadius = Radius.md.toPx()
                    setColor(p.surface3.toArgb())
                    setStroke(Hairline.roundToPx().coerceAtLeast(1), p.border.toArgb())
                }
                val h = Space.md.roundToPx()
                v.setPadding(h, 0, h, 0)
            }
            v.setTextColor(p.text.toArgb())
            v.setHintTextColor(p.textSecondary.toArgb())
            if (Build.VERSION.SDK_INT >= 29) v.textCursorDrawable?.setTintList(ColorStateList.valueOf(p.accent.toArgb()))
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    )
}
