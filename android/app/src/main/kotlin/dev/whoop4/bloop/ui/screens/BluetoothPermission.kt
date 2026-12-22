// Asking for the Bluetooth permission.
package dev.whoop4.bloop.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.whoop4.bloop.app.BandService
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.ui.theme.BloopColors
import kotlinx.coroutines.launch

private fun requiredPermissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_SCAN); add(Manifest.permission.BLUETOOTH_CONNECT) }
    else add(Manifest.permission.ACCESS_FINE_LOCATION)
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

private fun bluetoothGranted(c: Context) = requiredPermissions()
    .filter { it != Manifest.permission.POST_NOTIFICATIONS }
    .all { ContextCompat.checkSelfPermission(c, it) == PackageManager.PERMISSION_GRANTED }

/** Returns (granted, request). */
@Composable
internal fun rememberBluetoothPermission(): Pair<Boolean, () -> Unit> {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(bluetoothGranted(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = bluetoothGranted(ctx) }
    return granted to { launcher.launch(requiredPermissions()) }
}

@Composable
internal fun PermissionCard(request: () -> Unit) = CardBox(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Bluetooth permission needed", style = MaterialTheme.typography.titleMedium)
        Text("BLOOP needs the Nearby devices permission to find and talk to your band, and notifications to show a sync or live session in progress.",
            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
        PrimaryButton("Grant permission", onClick = request)
    }
}

internal fun act(ctx: Context, block: (BloopApplication) -> Unit) {
    BandService.ensureRunning(ctx)
    block(BloopApplication.from(ctx))
}
