package com.torchons.app.ui.taskdetail

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.torchons.app.R
import com.torchons.app.ui.help.HelpButton
import com.torchons.app.ui.help.HelpScreen

/**
 * The task page's top bar buttons: clone, edit, and the "?" help. [taskId] is null while the task
 * loads (clone and edit do nothing then). [memberCount] picks the help sections that depend on the
 * household's size.
 */
@Composable
internal fun TaskDetailTopBarActions(
    taskId: String?,
    memberCount: Int,
    onClone: (String) -> Unit,
    onEdit: (String) -> Unit,
) {
    IconButton(onClick = { taskId?.let(onClone) }) {
        Icon(
            imageVector = Icons.Default.ContentCopy,
            contentDescription = stringResource(R.string.task_detail_clone_cd),
            tint = MaterialTheme.colorScheme.onPrimary
        )
    }
    IconButton(onClick = { taskId?.let(onEdit) }) {
        Icon(
            imageVector = Icons.Default.Edit,
            contentDescription = stringResource(R.string.task_detail_edit_cd),
            tint = MaterialTheme.colorScheme.onPrimary
        )
    }
    HelpButton(HelpScreen.TASK_DETAIL, memberCount, tint = MaterialTheme.colorScheme.onPrimary)
}
