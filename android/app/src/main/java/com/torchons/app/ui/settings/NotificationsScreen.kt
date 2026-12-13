package com.torchons.app.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.torchons.app.R
import com.torchons.app.notifications.NotificationChannels
import com.torchons.app.ui.common.PrimaryTopBar

private val ALL_CHANNEL_IDS = listOf(
    NotificationChannels.REMINDERS_DAILY, NotificationChannels.REMINDERS_OVERDUE,
    NotificationChannels.REMINDERS_TODAY, NotificationChannels.ACTIVITY_SOLO,
    NotificationChannels.ACTIVITY_WITH_ME, NotificationChannels.ACTIVITY_WITHOUT_ME,
    NotificationChannels.REQUESTS_ASSIGNED, NotificationChannels.REQUESTS_REVOTE,
    NotificationChannels.REQUESTS_REVOTE_ANSWERED,
)

/**
 * Every notification of the app on one screen, in three sections that follow the Android
 * channel groups: reminders, household activity, requests. Each row is one switch (the server
 * stops sending, or the phone stops posting) over a sentence about its rhythm. A row whose
 * Android channel the member blocked says so and is greyed: Android's own block wins, and it is
 * read again each time the screen comes back (the member may have just changed it there).
 */
@Composable
fun NotificationsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val s by viewModel.settings.collectAsState()
    val modules by viewModel.modules.collectAsState()
    // Until GET /api/modules answers the list is empty: the reminders stay shown meanwhile.
    val remindersModule = modules.firstOrNull { it.key == "reminders" }?.enabled ?: true
    LaunchedEffect(Unit) { viewModel.refreshModules() }

    var blocked by remember { mutableStateOf(emptySet<String>()) }
    LifecycleResumeEffect(Unit) {
        blocked = ALL_CHANNEL_IDS.filter { NotificationChannels.isBlocked(context, it) }.toSet()
        onPauseOrDispose { }
    }

    // POST_NOTIFICATIONS (Android 13+) is asked here, when a member turns a notification on, so
    // that they know what it is about. The choice is saved whatever the answer: a refusal only
    // keeps the system from showing it, and Android's settings can grant it again.
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun onToggle(enabled: Boolean, persist: (Boolean) -> Unit) {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (enabled && needsPermission) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        persist(enabled)
    }

    Scaffold(
        topBar = { PrimaryTopBar(title = stringResource(R.string.settings_notif_section_title), onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            RemindersSection(s, viewModel, remindersModule, blocked, ::onToggle)

            ActivitySection(s, viewModel, blocked, ::onToggle)

            RequestsSection(s, viewModel, blocked, ::onToggle)

            AndroidSettingsRow()
        }
    }
}

/** The line of Réglages that opens [NotificationsScreen]. */
@Composable
fun NotificationsRow(onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.Notifications,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_notif_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.settings_notif_row_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RemindersSection(
    s: UserSettingsState, viewModel: SettingsViewModel, remindersModule: Boolean,
    blocked: Set<String>, onToggle: (Boolean, (Boolean) -> Unit) -> Unit,
) {
    NotifSection(R.string.notif_group_reminders) {
        if (remindersModule) {
            NotifRow(
                title = stringResource(R.string.settings_notif_daily_title),
                rhythm = stringResource(R.string.notif_rhythm_daily, s.notifHour),
                blocked = NotificationChannels.REMINDERS_DAILY in blocked,
                checked = s.notifDaily,
                onChange = { onToggle(it, viewModel::setNotifDaily) },
            )
            if (s.notifDaily && NotificationChannels.REMINDERS_DAILY !in blocked) {
                NotifHourPicker(hour = s.notifHour, onCommit = viewModel::setNotifHour)
            }
            RowDivider()
            NotifRow(
                title = stringResource(R.string.settings_notif_urgent_title),
                rhythm = stringResource(R.string.notif_rhythm_overdue, s.notifOverdueHour),
                blocked = NotificationChannels.REMINDERS_OVERDUE in blocked,
                checked = s.notifUrgent,
                onChange = { onToggle(it, viewModel::setNotifUrgent) },
            )
            if (s.notifUrgent && NotificationChannels.REMINDERS_OVERDUE !in blocked) {
                NotifHourPicker(hour = s.notifOverdueHour, onCommit = viewModel::setNotifOverdueHour)
            }
            RowDivider()
        }
        NotifRow(
            title = stringResource(R.string.settings_notif_today_title),
            rhythm = stringResource(R.string.notif_rhythm_today),
            blocked = NotificationChannels.REMINDERS_TODAY in blocked,
            checked = s.notifTodayReminders,
            onChange = { onToggle(it, viewModel::setNotifTodayReminders) },
        )
    }
}

@Composable
private fun ActivitySection(
    s: UserSettingsState, viewModel: SettingsViewModel,
    blocked: Set<String>, onToggle: (Boolean, (Boolean) -> Unit) -> Unit,
) {
    NotifSection(R.string.notif_group_activity) {
        NotifRow(
            title = stringResource(R.string.settings_notif_solo_title),
            rhythm = stringResource(R.string.notif_rhythm_solo),
            blocked = NotificationChannels.ACTIVITY_SOLO in blocked,
            checked = s.notifSolo,
            onChange = { onToggle(it, viewModel::setNotifSolo) },
        )
        RowDivider()
        NotifRow(
            title = stringResource(R.string.settings_notif_collective_with_me_title),
            rhythm = stringResource(R.string.notif_rhythm_with_me),
            blocked = NotificationChannels.ACTIVITY_WITH_ME in blocked,
            checked = s.notifCollectiveWithMe,
            onChange = { onToggle(it, viewModel::setNotifCollectiveWithMe) },
        )
        // « Without me » means nothing in a household of two.
        if (s.foyerMemberCount > 2) {
            RowDivider()
            NotifRow(
                title = stringResource(R.string.settings_notif_collective_without_me_title),
                rhythm = stringResource(R.string.notif_rhythm_without_me),
                blocked = NotificationChannels.ACTIVITY_WITHOUT_ME in blocked,
                checked = s.notifCollectiveWithoutMe,
                onChange = { onToggle(it, viewModel::setNotifCollectiveWithoutMe) },
            )
        }
    }
}

@Composable
private fun RequestsSection(
    s: UserSettingsState, viewModel: SettingsViewModel,
    blocked: Set<String>, onToggle: (Boolean, (Boolean) -> Unit) -> Unit,
) {
    NotifSection(R.string.notif_group_requests) {
        NotifRow(
            title = stringResource(R.string.notif_assigned_title),
            rhythm = stringResource(R.string.notif_rhythm_assigned),
            blocked = NotificationChannels.REQUESTS_ASSIGNED in blocked,
            checked = s.notifTodayAnnouncement,
            onChange = { onToggle(it, viewModel::setNotifTodayAnnouncement) },
        )
        RowDivider()
        NotifRow(
            title = stringResource(R.string.notif_revote_title),
            rhythm = stringResource(R.string.notif_rhythm_revote),
            blocked = NotificationChannels.REQUESTS_REVOTE in blocked,
            checked = s.notifRevote,
            onChange = { onToggle(it, viewModel::setNotifRevote) },
        )
        RowDivider()
        NotifRow(
            title = stringResource(R.string.notif_revote_answered_title),
            rhythm = stringResource(R.string.notif_rhythm_revote_answered),
            blocked = NotificationChannels.REQUESTS_REVOTE_ANSWERED in blocked,
            checked = s.notifRevoteAnswered,
            onChange = { onToggle(it, viewModel::setNotifRevoteAnswered) },
        )
    }
}

@Composable
private fun NotifSection(titleRes: Int, content: @Composable () -> Unit) {
    Column {
        Text(
            text = stringResource(titleRes),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { content() }
        }
    }
}

@Composable
private fun RowDivider() = HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

/** One notification: its switch over a sentence of rhythm, or « Bloquée dans Android » (greyed). */
@Composable
private fun NotifRow(
    title: String,
    rhythm: String,
    blocked: Boolean,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    SettingSwitch(
        title = title,
        subtitle = if (blocked) stringResource(R.string.notif_blocked_in_android) else rhythm,
        checked = checked,
        onCheckedChange = onChange,
        enabled = !blocked,
    )
}

/** Opens the app's notification page in Android: sound, vibration, one block per category. */
@Composable
private fun AndroidSettingsRow() {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable {
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.notif_android_settings_title),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = stringResource(R.string.notif_android_settings_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
