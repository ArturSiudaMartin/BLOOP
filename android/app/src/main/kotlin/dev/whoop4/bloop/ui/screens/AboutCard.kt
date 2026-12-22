// Device settings card: app version and disclaimer.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.app.BloopApplication

@Composable
internal fun AboutCard(app: BloopApplication) = CardBox(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("About", style = MaterialTheme.typography.titleMedium)
        Row2("Version", app.updater.currentVersion)
        Text("BLOOP is an independent project, not affiliated with or endorsed by WHOOP, Inc. WHOOP is a trademark of WHOOP, Inc.",
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
    }
}
