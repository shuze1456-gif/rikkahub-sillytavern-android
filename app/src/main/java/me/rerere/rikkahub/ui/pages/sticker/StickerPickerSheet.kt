package me.rerere.rikkahub.ui.pages.sticker

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.sticker.Sticker
import me.rerere.rikkahub.data.sticker.StickerGroup
import me.rerere.rikkahub.data.sticker.StickerRepository
import java.io.File

private const val UNGROUPED = ""

@Composable
fun StickerPickerSheet(
    repository: StickerRepository,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    permissions: @Composable () -> Unit = {},
) {
    val library by repository.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var managing by remember { mutableStateOf(false) }
    var pendingOnly by remember { mutableStateOf(false) }
    var selectedGroup by remember { mutableStateOf<String?>(null) }
    var groupDialog by remember { mutableStateOf(false) }
    var groupTarget by remember { mutableStateOf<StickerGroup?>(null) }
    var deletingGroup by remember { mutableStateOf<StickerGroup?>(null) }
    var editing by remember { mutableStateOf<Sticker?>(null) }
    var deleting by remember { mutableStateOf<Sticker?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val errorMessage = stringResource(R.string.local_stickers_operation_failed)

    fun operate(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            notice = null
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = errorMessage
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(repository) {
        try {
            repository.refresh()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            notice = errorMessage
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val importDocuments = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            operate {
                val result = repository.importStickers(uris, selectedGroup?.takeIf(String::isNotEmpty))
                notice = context.getString(R.string.local_stickers_import_result, result.imported, result.failed)
            }
        }
    }

    val selected = library.groups.firstOrNull { it.id == selectedGroup }
    val grouped = stickersInGroup(library.stickers, selectedGroup)
    val visible = if (managing && pendingOnly) grouped.filterNot { it.hasAiDescription } else grouped

    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 680.dp)
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.local_stickers_title), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { managing = !managing }, enabled = !busy) {
                        Text(stringResource(if (managing) R.string.local_stickers_picker else R.string.local_stickers_manage))
                    }
                }
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedGroup == null,
                        onClick = { selectedGroup = null },
                        label = { Text(stringResource(R.string.local_stickers_all)) },
                    )
                    FilterChip(
                        selected = selectedGroup == UNGROUPED,
                        onClick = { selectedGroup = UNGROUPED },
                        label = { Text(stringResource(R.string.local_stickers_ungrouped)) },
                    )
                    library.groups.forEach { group ->
                        FilterChip(
                            selected = selectedGroup == group.id,
                            onClick = { selectedGroup = group.id },
                            label = { Text(group.name) },
                        )
                    }
                }
            }

            if (managing || library.stickers.isEmpty()) {
                item {
                    Button(
                        onClick = { importDocuments.launch(arrayOf("image/png", "image/jpeg", "image/webp", "image/gif")) },
                        enabled = !busy,
                    ) { Text(stringResource(R.string.local_stickers_import)) }
                    Text(stringResource(R.string.local_stickers_formats), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (managing) {
                item {
                    FilterChip(
                        selected = pendingOnly,
                        onClick = { pendingOnly = !pendingOnly },
                        enabled = !busy,
                        label = { Text(stringResource(R.string.local_stickers_pending_filter)) },
                    )
                }
                item { permissions() }
                item {
                    TextButton(
                        onClick = {
                            groupTarget = null
                            groupDialog = true
                        },
                        enabled = !busy,
                    ) { Text(stringResource(R.string.local_stickers_group_create)) }
                    if (selected != null) {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            TextButton(onClick = {
                                groupTarget = selected
                                groupDialog = true
                            }, enabled = !busy) {
                                Text(stringResource(R.string.local_stickers_rename))
                            }
                            TextButton(onClick = { operate { repository.sortGroup(selected.id, -1) } }, enabled = !busy) {
                                Text(stringResource(R.string.local_stickers_move_prev))
                            }
                            TextButton(onClick = { operate { repository.sortGroup(selected.id, 1) } }, enabled = !busy) {
                                Text(stringResource(R.string.local_stickers_move_next))
                            }
                            TextButton(onClick = { deletingGroup = selected }, enabled = !busy) {
                                Text(stringResource(R.string.local_stickers_delete))
                            }
                        }
                    }
                }
            }
            notice?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.primary) } }
            if (busy) item { Text(stringResource(R.string.local_stickers_working)) }
            if (visible.isEmpty()) item {
                Text(stringResource(
                    if (managing && pendingOnly) R.string.local_stickers_pending_empty else R.string.local_stickers_empty,
                ))
            }

            items(visible, key = { it.id }) { sticker ->
                Column {
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !busy) {
                            if (managing) {
                                notice = null
                                editing = sticker
                            } else onSelect(sticker.id)
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StickerPreview(repository, sticker, Modifier.size(58.dp))
                        Column {
                            Text(sticker.name, style = MaterialTheme.typography.titleSmall)
                            if (sticker.hasAiDescription) {
                                Text(sticker.description, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            } else {
                                Text(
                                    stringResource(R.string.local_stickers_description_pending),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (sticker.tags.isNotEmpty()) {
                                Text(sticker.tags.joinToString(" · "), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                        }
                    }
                    if (managing) {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            TextButton(onClick = {
                                notice = null
                                editing = sticker
                            }, enabled = !busy) {
                                Text(stringResource(R.string.local_stickers_edit))
                            }
                            TextButton(onClick = { operate { repository.sortSticker(sticker.id, -1) } }, enabled = !busy) {
                                Text(stringResource(R.string.local_stickers_move_prev))
                            }
                            TextButton(onClick = { operate { repository.sortSticker(sticker.id, 1) } }, enabled = !busy) {
                                Text(stringResource(R.string.local_stickers_move_next))
                            }
                            TextButton(onClick = { deleting = sticker }, enabled = !busy) {
                                Text(stringResource(R.string.local_stickers_delete))
                            }
                        }
                    }
                }
            }
        }
    }

    if (groupDialog) {
        val group = groupTarget
        var name by remember(group?.id) { mutableStateOf(group?.name.orEmpty()) }
        AlertDialog(
            onDismissRequest = { groupDialog = false },
            title = { Text(stringResource(if (group == null) R.string.local_stickers_group_create else R.string.local_stickers_rename)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text(stringResource(R.string.local_stickers_name)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && !busy,
                    onClick = {
                        groupDialog = false
                        operate {
                            if (group == null) {
                                selectedGroup = repository.createGroup(name).id
                            } else {
                                repository.renameGroup(group.id, name)
                            }
                        }
                    },
                ) { Text(stringResource(R.string.local_stickers_save)) }
            },
            dismissButton = { TextButton(onClick = { groupDialog = false }) { Text(stringResource(R.string.local_stickers_cancel)) } },
        )
    }

    deletingGroup?.let { group ->
        DeleteConfirmation(
            title = group.name,
            content = stringResource(R.string.local_stickers_delete_group_note),
            onCancel = { deletingGroup = null },
            onDelete = {
                deletingGroup = null
                operate {
                    repository.deleteGroup(group.id)
                    if (selectedGroup == group.id) selectedGroup = UNGROUPED
                }
            },
        )
    }
    deleting?.let { sticker ->
        DeleteConfirmation(
            title = sticker.name,
            content = stringResource(R.string.local_stickers_delete_note),
            onCancel = { deleting = null },
            onDelete = {
                deleting = null
                operate { repository.deleteSticker(sticker.id) }
            },
        )
    }
    editing?.let { sticker ->
        key(sticker.id) {
            val next = nextPendingSticker(grouped, sticker.id)
            EditStickerDialog(
                repository, sticker, library.groups,
                canAdvance = next != null,
                busy = busy,
                error = notice,
                onDismiss = { if (!busy) editing = null },
            ) { name, description, tags, group, advance ->
                operate {
                    repository.updateSticker(sticker.id, name, description, tags, group)
                    val updated = stickersInGroup(repository.state.value.stickers, selectedGroup)
                    editing = if (advance) {
                        updated.firstOrNull { it.id == next?.id && !it.hasAiDescription }
                            ?: nextPendingSticker(updated, sticker.id)
                    } else null
                }
            }
        }
    }
}

private fun stickersInGroup(stickers: List<Sticker>, group: String?): List<Sticker> = when (group) {
    null -> stickers
    UNGROUPED -> stickers.filter { it.groupId == null }
    else -> stickers.filter { it.groupId == group }
}

@Composable
private fun StickerPreview(repository: StickerRepository, sticker: Sticker, modifier: Modifier) {
    val image by produceState<File?>(null, repository, sticker.id) {
        value = try {
            repository.imageFile(sticker.id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    AsyncImage(
        model = image,
        contentDescription = sticker.name,
        modifier = modifier,
        contentScale = ContentScale.Fit,
    )
}

@Composable
private fun EditStickerDialog(
    repository: StickerRepository,
    sticker: Sticker,
    groups: List<StickerGroup>,
    canAdvance: Boolean,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (String, String, List<String>, String?, Boolean) -> Unit,
) {
    var name by remember(sticker.id) { mutableStateOf(sticker.name) }
    var description by remember(sticker.id) { mutableStateOf(sticker.description) }
    var tags by remember(sticker.id) { mutableStateOf(sticker.tags.joinToString(", ")) }
    var selectedGroup by remember(sticker.id) { mutableStateOf(sticker.groupId) }
    var chooseGroup by remember { mutableStateOf(false) }
    fun save(advance: Boolean) = onSave(name, description, tags.split(',', '，'), selectedGroup, advance)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.local_stickers_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StickerPreview(repository, sticker, Modifier.size(110.dp).align(Alignment.CenterHorizontally))
                if (!sticker.hasAiDescription) {
                    Text(stringResource(R.string.local_stickers_description_pending))
                }
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text(stringResource(R.string.local_stickers_name)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it.take(256) },
                    label = { Text(stringResource(R.string.local_stickers_description)) },
                    supportingText = { Text(stringResource(R.string.local_stickers_description_hint)) },
                    maxLines = 3,
                )
                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it.take(410) },
                    label = { Text(stringResource(R.string.local_stickers_tags)) },
                    maxLines = 2,
                )
                Column {
                    TextButton(onClick = { chooseGroup = true }) {
                        Text(
                            stringResource(
                                R.string.local_stickers_group_label,
                                groups.firstOrNull { it.id == selectedGroup }?.name
                                    ?: stringResource(R.string.local_stickers_ungrouped),
                            )
                        )
                    }
                    DropdownMenu(expanded = chooseGroup, onDismissRequest = { chooseGroup = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.local_stickers_ungrouped)) },
                            onClick = {
                                selectedGroup = null
                                chooseGroup = false
                            },
                        )
                        groups.forEach { group ->
                            DropdownMenuItem(
                                text = { Text(group.name) },
                                onClick = {
                                    selectedGroup = group.id
                                    chooseGroup = false
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !busy,
                onClick = { save(false) },
            ) { Text(stringResource(R.string.local_stickers_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.local_stickers_cancel)) }
            if (canAdvance) {
                TextButton(onClick = { save(true) }, enabled = name.isNotBlank() && !busy) {
                    Text(stringResource(R.string.local_stickers_save_next_pending))
                }
            }
        },
    )
}

@Composable
private fun DeleteConfirmation(title: String, content: String, onCancel: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = { Text(content) },
        confirmButton = { TextButton(onClick = onDelete) { Text(stringResource(R.string.local_stickers_delete)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.local_stickers_cancel)) } },
    )
}
