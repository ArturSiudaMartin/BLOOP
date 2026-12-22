// Device settings card: connecting Strava.
package dev.whoop4.bloop.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.ui.theme.BloopColors

@Composable
internal fun StravaCard(app: BloopApplication) = Collapsible("Strava",
    summary = if (app.strava.athlete.collectAsState().value != null) "Connected" else "Not connected") {
    val ctx = LocalContext.current
    val athlete by app.strava.athlete.collectAsState()
    var id by remember { mutableStateOf(app.settings.stravaClientId.orEmpty()) }
    var secret by remember { mutableStateOf(app.settings.stravaClientSecret.orEmpty()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Needs a Strava subscription: since June 2026 Strava only lets your own API application work while the " +
            "account that made it has a paid subscription (there's no separate API fee).",
            color = BloopColors.Caution, style = MaterialTheme.typography.bodyMedium)
        val a = athlete
        if (a != null) {
            Row2("Connected as", a)
            Text("Open an activity and tap Strava.", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            SecondaryButton("Disconnect", Modifier.fillMaxWidth()) { app.strava.disconnect() }
        } else {
            Text("Strava only lets apps upload through an API application, so you make your own (about a minute):\n" +
                "1. In a browser, sign in at strava.com/settings/api and create an app. Any name, category and website will do; " +
                "set Authorization Callback Domain to localhost.\n" +
                "2. Copy its Client ID and Client Secret below.\n" +
                "3. Tap Connect and approve. The keys stay on this phone.",
                color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(id, { id = it.filter(Char::isDigit).take(12) }, label = { Text("Client ID") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(secret, { secret = it.trim().take(64) }, label = { Text("Client Secret") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            PrimaryButton("Connect Strava", enabled = id.isNotEmpty() && secret.length >= 20, color = Color(0xFFFC5200)) {
                app.settings.stravaClientId = id; app.settings.stravaClientSecret = secret
                ctx.startActivity(Intent(Intent.ACTION_VIEW, app.strava.authorizeUri()))
            }
        }
    }
}
