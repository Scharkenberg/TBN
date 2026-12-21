package tbn.design

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.compose.ui.unit.dp
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The app lock, on this phone only: what unlocks the app (an app PIN, optionally with biometrics, or the phone's own
 * screen lock), and when it locks (at launch, or every time the app is left). The PIN is kept as a salted PBKDF2 hash.
 */
class AppLock(context: Context) {
    enum class Method(val label: String) { Off("Off"), Pin("PIN for this app"), Phone("Phone's screen lock") }
    enum class When(val label: String) { Launch("At launch"), Leave("Every time you leave the app") }

    private val prefs = context.getSharedPreferences("app_lock", Context.MODE_PRIVATE)
    // Unknown stored names (an enum renamed in an update) fall back instead of crashing at start.
    var method by mutableStateOf(prefs.getString("method", null).let { s -> Method.entries.firstOrNull { it.name == s } ?: Method.Off })
        private set
    var whenLocked by mutableStateOf(prefs.getString("when", null).let { s -> When.entries.firstOrNull { it.name == s } ?: When.Leave })
        private set
    var biometric by mutableStateOf(prefs.getBoolean("biometric", false))
        private set
    val pinLength get() = prefs.getInt("length", 0)

    /** Locked now: from the process start when on, then as [whenLocked] says. */
    var locked by mutableStateOf(method != Method.Off)
        private set

    /** A system prompt is up: its own screen stops the app, which must not lock it again. */
    var authenticating = false

    fun lock() {
        if (method != Method.Off) locked = true
    }

    fun unlock() {
        locked = false
    }

    /** The app went to the background. */
    fun onLeave() {
        if (whenLocked == When.Leave && !authenticating) lock()
    }

    fun setPin(pin: String) {
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        prefs.edit().putString("salt", salt.hex()).putString("hash", hash(pin, salt).hex()).putInt("length", pin.length)
            .putString("method", Method.Pin.name).apply()
        method = Method.Pin
    }

    /** Until when PIN entry waits after five wrong ones in a row; kept across restarts, cleared by the right PIN. */
    var waitUntil by mutableLongStateOf(prefs.getLong("wait_until", 0))
        private set

    /** Checks [pin] off the main thread (the hash is slow by design); unlocks, or counts a miss. */
    suspend fun tryPin(pin: String): Boolean {
        val ok = withContext(Dispatchers.Default) {
            val salt = prefs.getString("salt", null)?.unhex() ?: return@withContext false
            MessageDigest.isEqual(hash(pin, salt), prefs.getString("hash", "")!!.unhex())
        }
        val fails = if (ok) 0 else prefs.getInt("fails", 0) + 1
        waitUntil = if (fails >= 5) System.currentTimeMillis() + 30_000 else 0
        prefs.edit().putInt("fails", fails).putLong("wait_until", waitUntil).apply()
        if (ok) unlock()
        return ok
    }

    fun usePhoneLock() = choose(Method.Phone)

    fun off() {
        prefs.edit().remove("salt").remove("hash").remove("length").apply()
        choose(Method.Off)
        locked = false
    }

    private fun choose(m: Method) {
        prefs.edit().putString("method", m.name).apply()
        method = m
    }

    fun setWhen(w: When) {
        prefs.edit().putString("when", w.name).apply()
        whenLocked = w
    }

    fun useBiometric(on: Boolean) {
        prefs.edit().putBoolean("biometric", on).apply()
        biometric = on
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray {
        // SHA-256 from Android 8; the older ones have SHA-1 only. Either stays the same on one phone.
        val algorithm = if (Build.VERSION.SDK_INT >= 26) "PBKDF2WithHmacSHA256" else "PBKDF2WithHmacSHA1"
        return SecretKeyFactory.getInstance(algorithm).generateSecret(PBEKeySpec(pin.toCharArray(), salt, 20_000, 256)).encoded
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun String.unhex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

/** Whether the phone has a screen lock to use. */
fun Context.hasPhoneLock() = getSystemService(KeyguardManager::class.java).isDeviceSecure

/** Whether biometrics are enrolled and usable on their own (Android 10+). */
fun Context.hasBiometrics(): Boolean = when {
    Build.VERSION.SDK_INT >= 30 -> getSystemService(BiometricManager::class.java).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
    Build.VERSION.SDK_INT >= 29 -> @Suppress("DEPRECATION") getSystemService(BiometricManager::class.java).canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
    else -> false
}

/**
 * The system's own check: biometrics alone ([biometricOnly], Android 10+), or the phone's screen lock with biometrics
 * where it offers them. Android 10+ uses its biometric prompt; older ones the screen lock's own confirmation.
 */
@Composable
fun rememberSystemAuth(lock: AppLock, onResult: (Boolean) -> Unit): (biometricOnly: Boolean) -> Unit {
    val context = LocalContext.current
    val result by rememberUpdatedState(onResult)
    val confirm = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        lock.authenticating = false
        result(it.resultCode == Activity.RESULT_OK)
    }
    return remember {
        { biometricOnly ->
            lock.authenticating = true
            if (Build.VERSION.SDK_INT >= 29) {
                val b = BiometricPrompt.Builder(context).setTitle(context.getString(R.string.unlock_app, context.getString(R.string.app_name)))
                if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(
                    if (biometricOnly) BiometricManager.Authenticators.BIOMETRIC_WEAK
                    else BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                ) else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(!biometricOnly)
                if (biometricOnly) b.setNegativeButton("Use PIN", context.mainExecutor) { _, _ ->
                    lock.authenticating = false
                    result(false)
                }
                b.build().authenticate(CancellationSignal(), context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) {
                        lock.authenticating = false
                        result(true)
                    }

                    override fun onAuthenticationError(code: Int, message: CharSequence) {
                        lock.authenticating = false
                        result(false)
                    }
                })
            } else {
                @Suppress("DEPRECATION")
                val intent = context.getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent(context.getString(R.string.unlock_app, context.getString(R.string.app_name)), null)
                if (intent == null) {
                    lock.authenticating = false
                    result(false)
                } else confirm.launch(intent)
            }
        }
    }
}

/** The app with its lock: while locked, an opaque screen over everything that takes every touch and the back key. */
@Composable
fun LockGate(lock: AppLock, content: @Composable () -> Unit) {
    val outer = LocalLifecycleOwner.current.lifecycle
    val gated = remember(outer) { LockedLifecycle(outer) }
    DisposableEffect(gated) { onDispose { outer.removeObserver(gated) } }
    SideEffect { gated.open = !lock.locked }
    Box(Modifier.fillMaxSize()) {
        // Under the lock the screens stay composed (nothing is lost) but act stopped: no fetches, read receipts or cleared
        // notifications, no back handling. TalkBack finds nothing of them.
        CompositionLocalProvider(LocalLifecycleOwner provides gated) {
            Box(if (lock.locked) Modifier.clearAndSetSemantics {} else Modifier) { content() }
        }
        if (lock.locked) LockScreen(lock)
    }
}

/** The window's lifecycle, held at CREATED while not [open]. */
private class LockedLifecycle(private val outer: Lifecycle) : LifecycleOwner, LifecycleEventObserver {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
    var open = false
        set(value) {
            field = value
            sync()
        }

    init {
        outer.addObserver(this)
    }

    override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) = sync()

    private fun sync() {
        val s = outer.currentState
        registry.currentState = if (open || s < Lifecycle.State.STARTED) s else Lifecycle.State.CREATED
    }
}

@Composable
private fun LockScreen(lock: AppLock) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var entered by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val auth = rememberSystemAuth(lock) { ok -> if (ok) lock.unlock() }
    val byPhone = lock.method == AppLock.Method.Phone
    val bio = lock.method == AppLock.Method.Pin && lock.biometric && context.hasBiometrics()
    // Back while locked leaves the app instead of revealing it.
    BackHandler { (context as? Activity)?.moveTaskToBack(true) }
    // The system check comes up by itself: the phone's lock, or biometrics with the PIN as fallback.
    LaunchedEffect(Unit) { if ((byPhone && context.hasPhoneLock()) || bio) auth(!byPhone) }
    LaunchedEffect(wrong) {
        if (wrong) {
            delay(600)
            wrong = false
            entered = ""
        }
    }
    fun type(d: Char) {
        if (wrong || System.currentTimeMillis() < lock.waitUntil || entered.length >= lock.pinLength) return
        entered += d
        if (entered.length == lock.pinLength) scope.launch { if (!lock.tryPin(entered)) wrong = true }
    }
    // The name and the dots, and the keys: under each other, or side by side on a wide screen.
    val head: @Composable () -> Unit = {
        Centred {
            Icon(Icons.Rounded.Lock, null, Modifier.size(40.dp), tint = p.accentInk)
            Spacer(Modifier.height(Space.md))
            Text(stringResource(R.string.app_name) + " is locked", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(Space.xl))
            // The phone's screen lock was removed since: nothing can check it, and the phone is open anyway. The lock goes off.
            if (byPhone && !context.hasPhoneLock()) {
                Text("The phone has no screen lock any more", color = p.textSecondary, style = MaterialTheme.typography.bodySmall)
                TbnTextButton(lock::off) { Text("Unlock and turn the app lock off", style = MaterialTheme.typography.labelLarge, color = p.accentInk) }
                return@Centred
            }
            if (byPhone) {
                TbnTextButton({ auth(false) }) { Text("Unlock", style = MaterialTheme.typography.labelLarge, color = p.accentInk) }
                return@Centred
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                repeat(lock.pinLength) { i ->
                    Box(Modifier.size(12.dp).clip(CircleShape).background(if (wrong) p.error else if (i < entered.length) p.accent else p.border))
                }
            }
            // The line goes when the wait is over, not at the next tap.
            LaunchedEffect(lock.waitUntil) {
                now = System.currentTimeMillis()
                if (lock.waitUntil > now) {
                    delay(lock.waitUntil - now)
                    now = System.currentTimeMillis()
                }
            }
            if (now < lock.waitUntil) Text("Too many tries: wait half a minute", Modifier.padding(top = Space.md), color = p.error, style = MaterialTheme.typography.bodySmall)
        }
    }
    val keypad: @Composable () -> Unit = {
        Centred {
            val keys = listOf("123", "456", "789", "b0<")
            keys.forEach { row ->
                Row(Modifier.padding(vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                    row.forEach { k ->
                        val m = Modifier.size(68.dp).clip(CircleShape)
                        when (k) {
                            'b' -> if (bio) Box(m.tap(label = "Biometrics") { auth(true) }, contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Fingerprint, "Unlock with biometrics", Modifier.size(28.dp), tint = p.accentInk)
                            } else Spacer(m)
                            '<' -> Box(m.tap { entered = entered.dropLast(1) }, contentAlignment = Alignment.Center) {
                                Icon(Icons.AutoMirrored.Rounded.Backspace, "Delete", Modifier.size(24.dp), tint = p.textSecondary)
                            }
                            else -> Box(m.background(p.surface3).tap { type(k) }, contentAlignment = Alignment.Center) {
                                Text(k.toString(), style = MaterialTheme.typography.headlineSmall)
                            }
                        }
                    }
                }
            }
        }
    }
    Box(Modifier.fillMaxSize().background(p.background).pointerInput(Unit) {}.safeDrawingPadding(), contentAlignment = Alignment.Center) {
        when {
            byPhone -> head()
            isSideways() -> Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { head() }
                Box(Modifier.weight(1f)) { keypad() }
            }
            else -> Column {
                head()
                keypad()
            }
        }
    }
}

@Composable
private fun Centred(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(Space.md), horizontalAlignment = Alignment.CenterHorizontally, content = content)
