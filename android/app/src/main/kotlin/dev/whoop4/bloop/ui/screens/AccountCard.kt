package dev.whoop4.bloop.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.ui.theme.BloopColors
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private tailrec fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

/** Optional login (Google, or email and password), and the state of the account's copy of the history. */
@Composable
internal fun AccountCard(app: BloopApplication) {
    if (!app.account.available) return
    val s by app.account.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    /** Runs one step; it returns an error text or null, and [done] is shown on success. */
    fun run(done: String? = null, step: suspend () -> String?) {
        busy = true; message = null
        scope.launch {
            try { val e = step(); message = e ?: done; isError = e != null } finally { busy = false }
        }
    }

    Collapsible("Account", summary = when { s.email == null -> "Not logged in"; !s.verified -> "Confirm email"; s.needsConsent -> "Needs you"; s.syncing -> "syncing…"; else -> "Logged in" },
        alert = s.email != null && (!s.verified || s.needsConsent)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val email = s.email
            when {
                email == null -> LoginForm(app, busy, onGoogle = { ctx.activity()?.let { a -> run { app.account.logInWithGoogle(a) } } }, run = ::run)
                !s.verified -> {
                    Body("We sent a link to $email. Open it to confirm the address, then come back here. Nothing is uploaded until then.")
                    PrimaryButton("I've confirmed it", enabled = !busy) { run { app.account.checkVerified() } }
                    SecondaryButton("Send the email again", Modifier.fillMaxWidth(), enabled = !busy) { run("Sent. Check your spam folder too.") { app.account.sendVerification() } }
                    SecondaryButton("Log out", Modifier.fillMaxWidth(), enabled = !busy) { run { app.account.logOut(); null } }
                }
                s.needsConsent -> {
                    Body("You're logged in as $email, but the history on this phone belongs to another BLOOP account. Nothing syncs until you choose.")
                    PrimaryButton("Add it to this account", enabled = !busy) { app.account.combine() }
                    SecondaryButton("Log out", Modifier.fillMaxWidth(), enabled = !busy) { run { app.account.logOut(); null } }
                }
                else -> {
                    Row2("Logged in as", email)
                    Row2("Last synced", if (s.syncing) "syncing…" else if (s.lastSyncAt == 0L) "not yet"
                        else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.lastSyncAt)))
                    Body("Your profile, daily scores, sleep and activities are saved to your account. Log in on another phone to get them there. " +
                        "Heart-rate graphs, your wake alarm and your Strava login stay on each phone.")
                    s.error?.let { Text(it, color = BloopColors.Strain, style = MaterialTheme.typography.bodyMedium) }
                    PrimaryButton("Sync account now", enabled = !busy && !s.syncing) { app.account.syncSoon(0) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton("Log out", Modifier.weight(1f), enabled = !busy) { run { app.account.logOut(); null } }
                        SecondaryButton("Delete account", Modifier.weight(1f), enabled = !busy) { confirmDelete = true }
                    }
                }
            }
            message?.let { Text(it, color = if (isError) BloopColors.Strain else BloopColors.Recovery, style = MaterialTheme.typography.bodyMedium) }
        }
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete your account?") },
        text = { Text("This deletes your login and everything stored in your account. It can't be undone. The history on this phone stays.") },
        confirmButton = { TextButton({ confirmDelete = false; run("Account deleted.") { app.account.delete() } }) { Text("Delete account", color = BloopColors.Strain) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
        containerColor = BloopColors.Surface,
    )
}

@Composable
private fun LoginForm(app: BloopApplication, busy: Boolean, onGoogle: () -> Unit, run: (String?, suspend () -> String?) -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }   // never saved
    val emailOk = android.util.Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
    Body("Log in to carry your history to another phone. You don't need an account to use BLOOP. " +
        "When you log in, your profile, daily scores, sleep and activities are stored online in your account (Google Firebase).")
    if (app.account.googleAvailable) {
        PrimaryButton("Continue with Google", enabled = !busy, onClick = onGoogle)
        Text("or use your email", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
    }
    OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false))
    OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton("Log in", Modifier.weight(1f), enabled = !busy && emailOk && password.isNotEmpty()) { run(null) { app.account.logIn(email, password) } }
        SecondaryButton("Create account", Modifier.weight(1f), enabled = !busy && emailOk && password.length >= 6) { run(null) { app.account.register(email, password) } }
    }
    TextButton({ run("If that email has an account, a reset link is on its way.") { app.account.resetPassword(email) } }, enabled = !busy && emailOk) { Text("Forgot password?") }
}

@Composable
private fun Body(text: String) = Text(text, color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
