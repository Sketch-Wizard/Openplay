@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package org.openplay.player

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class Act { Rename, Details, Share, Private, Move, Copy, Delete, Restore, Play, Select, Hide }

data class MenuTarget(val title: String, val videos: List<Video>, val isFolder: Boolean, val multi: Boolean = false)

sealed interface Dlg {
    data class Menu(val t: MenuTarget) : Dlg
    data class Rename(val t: MenuTarget) : Dlg
    data class Details(val t: MenuTarget) : Dlg
    data class Delete(val t: MenuTarget) : Dlg
    data class Dest(val videos: List<Video>, val copy: Boolean) : Dlg
}

class Pending(val then: (() -> Unit)?, val denied: (() -> Unit)?)

typealias MenuEntry = Triple<Act, ImageVector, Int>

val videoMenu: List<MenuEntry> = listOf(
    Triple(Act.Select, Icons.Rounded.CheckBox, R.string.select),
    Triple(Act.Rename, Icons.Rounded.Edit, R.string.rename),
    Triple(Act.Details, Icons.Rounded.Info, R.string.details),
    Triple(Act.Share, Icons.Rounded.Share, R.string.share),
    Triple(Act.Move, Icons.Rounded.FolderOpen, R.string.move_to),
    Triple(Act.Copy, Icons.Rounded.ContentCopy, R.string.copy_to),
    Triple(Act.Private, Icons.Rounded.Lock, R.string.move_private),
    Triple(Act.Delete, Icons.Rounded.Delete, R.string.delete)
)

val folderMenu: List<MenuEntry> = listOf(
    Triple(Act.Select, Icons.Rounded.CheckBox, R.string.select),
    Triple(Act.Rename, Icons.Rounded.Edit, R.string.rename_folder),
    Triple(Act.Details, Icons.Rounded.Info, R.string.details),
    Triple(Act.Private, Icons.Rounded.Lock, R.string.move_all_private),
    Triple(Act.Hide, Icons.Rounded.VisibilityOff, R.string.hide_folder),
    Triple(Act.Delete, Icons.Rounded.Delete, R.string.delete_folder)
)

val vaultMenu: List<MenuEntry> = listOf(
    Triple(Act.Select, Icons.Rounded.CheckBox, R.string.select),
    Triple(Act.Play, Icons.Rounded.PlayArrow, R.string.play),
    Triple(Act.Restore, Icons.Rounded.LockOpen, R.string.remove_private),
    Triple(Act.Details, Icons.Rounded.Info, R.string.details),
    Triple(Act.Delete, Icons.Rounded.Delete, R.string.delete)
)

@Composable
fun ActionSheet(title: String, actions: List<MenuEntry>, onPick: (Act) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.padding(start = 8.dp, bottom = 10.dp))
            actions.forEach { (act, icon, label) ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { onPick(act) }
                        .padding(horizontal = 12.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(icon, null, tint = if (act == Act.Delete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(16.dp))
                    Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/** Move / copy: a bottom sheet with the folders to choose from and a "New folder" entry. */
@Composable
fun DestSheet(title: String, options: List<String>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var naming by remember { mutableStateOf(false) }
    if (naming) {
        NameDialog(stringResource(R.string.new_folder), stringResource(R.string.folder_name),
            onOk = { n -> naming = false; onPick("Movies/" + n.trim('/', ' ') + "/") }, onDismiss = { naming = false })
    }
    ModalBottomSheet(onDismissRequest = onDismiss, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
            Text(title, style = MaterialTheme.typography.titleMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.primaryContainer)
                    .clickable { naming = true }.padding(horizontal = 12.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.CreateNewFolder, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                Spacer(Modifier.width(16.dp))
                Text(stringResource(R.string.new_folder), color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.height(6.dp))
            LazyColumn(Modifier.heightIn(max = 420.dp).padding(bottom = 20.dp)) {
                itemsIndexed(options) { _, path ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { onPick(path) }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(Hidden.name(path), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(path, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NameDialog(title: String, hint: String, onOk: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text(hint) }) },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onOk(text.trim()) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
fun RenameDialog(initial: String, onOk: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(stringResource(R.string.rename)) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onOk(text.trim()) }) { Text(stringResource(R.string.rename)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
fun DetailsDialog(rows: List<Pair<String, String>>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(stringResource(R.string.details)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                rows.forEach { (k, v) ->
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text(k, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        Text(v)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } }
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onOk: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onClick = onOk) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

/** selected < 0 hides the radio buttons (plain list). */
@Composable
fun ChoiceDialog(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            LazyColumn {
                itemsIndexed(options) { i, o ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(i) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (selected >= 0) RadioButton(selected = i == selected, onClick = { onPick(i) })
                        Text(o, Modifier.padding(start = 4.dp))
                    }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}
