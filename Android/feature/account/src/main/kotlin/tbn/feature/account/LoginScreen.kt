package tbn.feature.account

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.view.autofill.AutofillManager
import android.view.inputmethod.EditorInfo
import android.view.View
import android.view.ViewStructure
import android.widget.EditText
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.launch
import tbn.core.Account
import tbn.core.SITE
import tbn.core.SITE_HOST
import tbn.design.*

/** [message]: why the user is here again, shown as the first error. */
@Composable
fun LoginScreen(account: Account, message: String?, onDone: () -> Unit) {
    val p = LocalPalette.current
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(message) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Read when called: a kept ::submit (the keyboard's Done) would hold an earlier value.
    fun ready() = !busy && email.isNotBlank() && password.isNotEmpty()
    fun submit() {
        if (!ready()) return
        busy = true
        error = null
        scope.launch {
            try {
                attempt({ error = it }) {
                    account.login(email.trim(), password)
                    // Ends the autofill session as a successful sign-in, so password managers offer to save the pair.
                    if (Build.VERSION.SDK_INT >= 26) context.getSystemService(AutofillManager::class.java)?.commit()
                    onDone()
                }
            } finally {
                busy = false
            }
        }
    }
    Box(Modifier.fillMaxSize().background(p.background).imePadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 380.dp).padding(Space.xxl), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Sign in", style = MaterialTheme.typography.headlineSmall)
            SiteLoginField({ email = it }, "Email", password = false) {}
            SiteLoginField({ password = it }, "Password", password = true, ::submit)
            error?.let { Text(it, color = p.error, style = MaterialTheme.typography.bodySmall) }
            PillButton(null, if (busy) "Signing in" else "Sign in", ::submit, filled = true, Modifier.fillMaxWidth(), enabled = ready(), height = 48.dp)
            // The site's own recovery, a popin on its sign-in page: opened there in the browser.
            val uri = LocalUriHandler.current
            TbnTextButton({ uri.openUri("$SITE/en/login") }, Modifier.align(Alignment.CenterHorizontally), color = p.textSecondary) { Text("Forgot password?") }
        }
    }
}


/** A plain EditText so the field can tell autofill services it belongs to the website's sign-in form. */
private class SiteField(context: Context) : EditText(context) {
    override fun onProvideAutofillStructure(structure: ViewStructure, flags: Int) {
        super.onProvideAutofillStructure(structure, flags)
        if (Build.VERSION.SDK_INT >= 26) structure.setWebDomain(SITE_HOST)
    }
}

@Composable
private fun SiteLoginField(onValue: (String) -> Unit, label: String, password: Boolean, onDone: () -> Unit) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    val latest = rememberUpdatedState(onValue)
    val done = rememberUpdatedState(onDone)
    var focused by remember { mutableStateOf(false) }
    val size = MaterialTheme.typography.bodyLarge.fontSize.value
    AndroidView(
        factory = { ctx ->
            SiteField(ctx).apply {
                hint = label
                isSingleLine = true
                textSize = size
                setOnFocusChangeListener { _, on -> focused = on }
                inputType = InputType.TYPE_CLASS_TEXT or if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                // A password field turns to a fixed-width font by itself.
                typeface = Typeface.DEFAULT
                // On its side the phone would otherwise cover the app with the keyboard's own field.
                imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or if (password) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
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
                    if (focused) setStroke(1.5.dp.roundToPx(), p.accentInk.toArgb()) else setStroke(Hairline.roundToPx(), p.border.toArgb())
                }
                val h = Space.md.roundToPx()
                v.setPadding(h, 0, h, 0)
            }
            v.setTextColor(p.text.toArgb())
            v.setHintTextColor(p.textSecondary.toArgb())
            if (Build.VERSION.SDK_INT >= 29) v.textCursorDrawable?.setTintList(ColorStateList.valueOf(p.accentInk.toArgb()))
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    )
}
