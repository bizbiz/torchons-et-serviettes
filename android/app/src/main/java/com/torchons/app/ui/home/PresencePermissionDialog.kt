package com.torchons.app.ui.home

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.torchons.app.R

/**
 * Why the app wants the location permission, shown at every opening while the household freeze is
 * on and the Wi-Fi name cannot be read (HomePresencePolicy.needsLocationExplanation).
 *
 * The switch starts ON (« detect absences »): the button then asks for the permission through the
 * system box. Switched OFF the button becomes « OK » and cuts the freeze of the WHOLE household
 * ([onDisableFreeze]). A refusal in the system box closes the window; it is back at the next opening.
 * After two refusals Android stops showing its box ([sendToSettings]): the button then opens the
 * app's page in the system settings, where the member grants the location by hand.
 */
@Composable
fun PresencePermissionDialog(
    sendToSettings: Boolean,
    onAnswered: (granted: Boolean) -> Unit,
    onDisableFreeze: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var detectAbsences by rememberSaveable { mutableStateOf(true) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onAnswered(granted)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.presence_location_title)) },
        text = {
            Column {
                Text(stringResource(R.string.presence_location_why))
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.presence_location_example),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.presence_location_switch),
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = detectAbsences, onCheckedChange = { detectAbsences = it })
                }
                if (!detectAbsences) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.presence_location_off_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when {
                        !detectAbsences -> onDisableFreeze()
                        sendToSettings -> {
                            onDismiss()
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                        else -> launcher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                    }
                },
            ) {
                Text(
                    stringResource(
                        when {
                            !detectAbsences -> R.string.common_ok
                            sendToSettings -> R.string.presence_location_open_settings
                            else -> R.string.presence_location_authorize
                        },
                    ),
                )
            }
        },
    )
}
