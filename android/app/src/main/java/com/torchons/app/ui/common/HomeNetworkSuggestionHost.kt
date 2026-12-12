package com.torchons.app.ui.common

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.torchons.app.R
import com.torchons.app.core.presence.HomeNetworkSuggestions
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class HomeNetworkSuggestionViewModel @Inject constructor(
    private val suggestions: HomeNetworkSuggestions,
) : ViewModel() {
    val pendingSsid = suggestions.pendingSsid

    fun add(onError: (UserError) -> Unit) {
        viewModelScope.launch { suggestions.accept()?.let(onError) }
    }

    fun decline() {
        viewModelScope.launch { suggestions.decline() }
    }

    fun postpone() = suggestions.postpone()
}

/**
 * Root-of-the-app host of « Add this Wi-Fi to your home networks? » (HomeNetworkSuggestions): the
 * offer follows the validation of a task wherever it is made (home, task sheet), so the dialog
 * lives above the navigation, not in one screen.
 */
@Composable
fun HomeNetworkSuggestionHost(viewModel: HomeNetworkSuggestionViewModel = hiltViewModel()) {
    val ssid by viewModel.pendingSsid.collectAsState()
    val context = LocalContext.current
    val name = ssid ?: return

    AlertDialog(
        onDismissRequest = viewModel::postpone,
        title = { Text(stringResource(R.string.home_network_title)) },
        text = {
            Column {
                Text(stringResource(R.string.home_network_text, name))
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.home_network_declined_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    viewModel.add { error -> Toast.makeText(context, error.message, Toast.LENGTH_LONG).show() }
                },
            ) { Text(stringResource(R.string.home_network_add)) }
        },
        dismissButton = {
            TextButton(onClick = viewModel::decline) { Text(stringResource(R.string.home_network_decline)) }
        },
    )
}
