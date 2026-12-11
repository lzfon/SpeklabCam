package com.spektralab.android.feature.editor.ui

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.spektralab.android.R
import com.spektralab.android.core.model.*
import com.spektralab.android.feature.editor.EditTransferPreview
import com.spektralab.android.feature.editor.EditorViewModel
import com.spektralab.android.ui.components.UiPrefs
import com.spektralab.android.ui.theme.TheiaShapes

/** A focused extension of the darkroom: choose fields, inspect targets, then apply once. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun EditToolsSheet(vm: EditorViewModel, presets: Boolean, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // LUT 模式下这套工具只承担「复制调色」：配方相关三件（名称 / 描述 / 存为配方）与胶片链路四组都不出现。
    val isLut = UiPrefs.isLutMode
    var page by rememberSaveable { mutableStateOf(if (presets) "presets" else "groups") }
    val initialGroups = if (isLut) EditGroup.LUT_COPY_DEFAULT.map { it.key } else EditGroup.DEFAULT.map { it.key }
    var groups by rememberSaveable { mutableStateOf(initialGroups) }
    var targetKeys by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var sourceJson by rememberSaveable { mutableStateOf<String?>(null) }
    val source = remember(sourceJson) { sourceJson?.let { EditTemplate.fromJson(org.json.JSONObject(it)) } }
    val groupNames = EditGroup.entries.map { groupName(it) }
    var sourceName by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var namingId by rememberSaveable { mutableStateOf<String?>(null) }
    var presetChoice by rememberSaveable { mutableStateOf<String?>(null) }
    var saveAsPreset by rememberSaveable { mutableStateOf(false) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<EditTransferPreview?>(null) }
    var loading by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val initialApplied by rememberSaveable { mutableIntStateOf(vm.editTransferRevision) }
    val catalog = vm.editPresets
    var savedAt by remember { mutableStateOf<Int?>(null) }
    val presetExportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")) { uri ->
        catalog.exportPresets(uri)
    }
    val presetImportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        catalog.importPresets(uri)
    }
    LaunchedEffect(page) { catalog.clearTransferMessage() }
    val selectedGroups = groups.mapNotNull { key -> EditGroup.entries.firstOrNull { it.key == key } }.toSet()
    val visibleGroups = if (isLut) EditGroup.entries.filter { it in EditGroup.LUT_COPY_GROUPS }
        else EditGroup.entries.filter { it != EditGroup.LUT && it != EditGroup.DATE }
    val enabled = vm.canTransferEdits && !catalog.pending
    val title = when (page) {
        "presets" -> R.string.edit_presets_title
        "save" -> R.string.edit_save_preset
        "rename" -> R.string.edit_rename_preset
        "targets" -> R.string.edit_select_targets
        "groups" -> if (isLut) R.string.edit_copy_grade_title else R.string.edit_copy_title
        else -> R.string.edit_copy_title
    }
    val invalidTemplateMessage = stringResource(R.string.edit_template_unreadable)
    val unavailableMessage = stringResource(R.string.edit_preview_error)
    val duplicate = name.isNotBlank() && catalog.items.any {
        it.id != namingId && it.name.equals(name.trim(), ignoreCase = true)
    }
    val validName = runCatching { EditPreset.normalizedName(name) }.isSuccess && !duplicate
    val selected = vm.photos.filter { it.toString() in targetKeys }

    LaunchedEffect(vm.editTransferRevision) {
        if (vm.editTransferRevision != initialApplied) onDismiss()
    }
    LaunchedEffect(catalog.revision) {
        savedAt?.let { if (catalog.revision != it && page in setOf("save", "rename")) { page = "presets"; savedAt = null; name = "" } }
    }
    LaunchedEffect(page, source, targetKeys, refresh, vm.photos) {
        if (page != "targets" || source == null) return@LaunchedEffect
        preview = null
        loading = true
        localError = null
        try { preview = vm.previewEditTransfer(source!!, selected) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { localError = unavailableMessage }
        finally { loading = false }
    }

    fun chooseTemplate(template: EditTemplate, label: String, copy: Boolean) {
        sourceJson = template.toJson().toString()
        sourceName = label
        // 复制到其他照片时默认不预选任何目标：避免一进来就把其余照片全选成待套用对象，
        // 需要用户在目标页逐行勾选（或手动点「全选」）后才会套用。
        targetKeys = if (copy) emptyList()
            else listOfNotNull(vm.currentUri?.toString())
        page = "targets"
        localError = null
    }

    ModalBottomSheet(onDismissRequest = { if (!vm.isApplyingEdits && !catalog.pending) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = TheiaShapes.sheet,
        containerColor = colors.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * .85f).dp)
            .imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (page != "presets" && page != "groups") IconButton(enabled = !vm.isApplyingEdits && !catalog.pending,
                    onClick = { page = if (presets || page in setOf("save", "rename")) "presets" else "groups"; localError = null }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.edit_back))
                } else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Icon(if (page == "presets") Icons.Rounded.Bookmarks else Icons.Rounded.ContentCopy, null, tint = colors.primary)
                }
                Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onDismiss, enabled = !vm.isApplyingEdits && !catalog.pending) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.edit_close))
                }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (page) {
                    "groups", "save" -> {
                        if (page == "save" || !isLut) {
                            OutlinedTextField(name, { name = it.take(48) },
                                label = { Text(stringResource(R.string.edit_preset_name)) }, singleLine = true,
                                isError = duplicate, enabled = enabled, modifier = Modifier.fillMaxWidth(), shape = TheiaShapes.control)
                            if (duplicate) Text(stringResource(R.string.edit_duplicate_name), color = colors.error, style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(note, { note = it.take(120) },
                                label = { Text("自定义描述：默认显示所选参数名") }, minLines = 2, maxLines = 4, enabled = enabled,
                                modifier = Modifier.fillMaxWidth(), shape = TheiaShapes.control)
                            if (page == "groups") Row(
                                Modifier.fillMaxWidth().clip(TheiaShapes.control)
                                    .background(if (saveAsPreset) colors.surfaceContainerHigh else colors.surfaceContainerLow)
                                    .clickable(enabled = enabled) { saveAsPreset = !saveAsPreset }
                                    .padding(horizontal = 12.dp, vertical = 4.dp).heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("复制并保存为我的配方", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Switch(saveAsPreset, onCheckedChange = null, enabled = enabled)
                            }
                        }
                        Text(stringResource(R.string.edit_groups_hint), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        visibleGroups.forEach { group ->
                            GroupChoice(group, group in selectedGroups, enabled) {
                                groups = if (group.key in groups) groups - group.key else groups + group.key
                            }
                        }
                        Text(stringResource(R.string.edit_local_values_hint), style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                    }
                    "rename" -> {
                        OutlinedTextField(name, { name = it.take(48) }, label = { Text(stringResource(R.string.edit_preset_name)) },
                            singleLine = true, enabled = enabled, isError = duplicate, shape = TheiaShapes.control,
                            modifier = Modifier.fillMaxWidth())
                        if (duplicate) Text(stringResource(R.string.edit_duplicate_name), color = colors.error)
                        OutlinedTextField(note, { note = it.take(120) },
                            label = { Text("自定义描述") }, minLines = 2, maxLines = 4, enabled = enabled,
                            modifier = Modifier.fillMaxWidth(), shape = TheiaShapes.control)
                    }
                    "presets" -> {
                        Text(stringResource(R.string.edit_presets_hint), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        if (catalog.pending) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (catalog.items.isEmpty() && catalog.ready) {
                            Text(stringResource(R.string.edit_presets_empty), style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(top = 24.dp, bottom = 4.dp))
                            Text(stringResource(R.string.edit_presets_empty_hint), style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant, modifier = Modifier.padding(bottom = 24.dp))
                        }
                        catalog.items.forEach { preset ->
                            val chosen = presetChoice == preset.id
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                    .clip(TheiaShapes.control)
                                    .clickable(enabled = enabled, role = Role.Button) { presetChoice = preset.id },
                                shape = TheiaShapes.control,
                                color = if (chosen) colors.primary.copy(alpha = .12f) else colors.surfaceContainerHigh,
                            ) {
                                Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(preset.name, style = MaterialTheme.typography.titleSmall,
                                            color = if (chosen) colors.primary else colors.onSurface,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(preset.note.ifBlank { preset.template.groups.joinToString(" · ") { groupNames[it.ordinal] } },
                                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(onClick = { namingId = preset.id; name = preset.name; note = preset.note; page = "rename" }, enabled = enabled) {
                                        Icon(Icons.Rounded.Edit, stringResource(R.string.edit_rename_named, preset.name), Modifier.size(20.dp))
                                    }
                                    IconButton(onClick = { deleteId = preset.id }, enabled = enabled) {
                                        Icon(Icons.Rounded.DeleteOutline, stringResource(R.string.edit_delete_named, preset.name), Modifier.size(20.dp))
                                    }
                                }
                            }
                        }
                        if (catalog.unsupported > 0) Text(stringResource(R.string.edit_unknown_presets, catalog.unsupported),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        if (catalog.error != null) TextButton(onClick = catalog::reload, enabled = !catalog.pending) {
                            Text(stringResource(R.string.edit_retry))
                        }
                        TextButton(onClick = { page = "save"; groups = EditGroup.DEFAULT.map { it.key }; name = ""; note = ""; namingId = null },
                            enabled = enabled, contentPadding = PaddingValues(0.dp)) {
                            Text("把当前调整存为配方")
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                presetExportLauncher.launch("SpekLab我的配方-" +
                                    java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).format(java.util.Date()) + ".json")
                            }, enabled = enabled && catalog.items.isNotEmpty(),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = TheiaShapes.control) {
                                Icon(Icons.Rounded.SaveAlt, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("导出配方", fontSize = 12.sp, maxLines = 1)
                            }
                            OutlinedButton(onClick = {
                                presetImportLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                            }, enabled = enabled,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = TheiaShapes.control) {
                                Icon(Icons.Rounded.FileOpen, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("导入配方", fontSize = 12.sp, maxLines = 1)
                            }
                        }
                        Text("导出为一个 JSON 文件，可换机备份；导入时同名配方更新、新名字新增。",
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        catalog.transferMessage?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.primary)
                        }
                    }                    "targets" -> {
                        Text(sourceName, style = MaterialTheme.typography.titleSmall)
                        Text(source?.groups?.joinToString(" · ") { groupNames[it.ordinal] }.orEmpty(),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { targetKeys = vm.photos.filter { presets || it != vm.currentUri }.map(Uri::toString) }, enabled = enabled) {
                                Text(stringResource(R.string.edit_select_all))
                            }
                            TextButton(onClick = { targetKeys = emptyList() }, enabled = enabled) { Text(stringResource(R.string.edit_clear_selection)) }
                        }
                        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        vm.photos.filter { presets || it != vm.currentUri }.forEach { uri ->
                            val row = preview?.targets?.firstOrNull { it.uri == uri }
                            TargetChoice(vm, uri, uri.toString() in targetKeys, enabled,
                                row?.name, row?.problem, row?.paperName, row?.notices.orEmpty(), row != null && !row.changed && row.problem == null) {
                                targetKeys = if (uri.toString() in targetKeys) targetKeys - uri.toString() else targetKeys + uri.toString()
                            }
                        }
                        if (vm.photos.size <= 1 && !presets) Text(stringResource(R.string.edit_no_targets), style = MaterialTheme.typography.bodyMedium)
                        if (vm.editTransferError != null) TextButton(onClick = { refresh++ }, enabled = enabled) { Text(stringResource(R.string.edit_refresh_preview)) }
                    }
                }
                (localError ?: catalog.error ?: if (page == "targets") vm.editTransferError else null)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error, modifier = Modifier.padding(vertical = 8.dp))
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            Button(onClick = {
                when (page) {
                    "groups" -> try {
                        val template = vm.captureEditTemplate(selectedGroups)
                        if (saveAsPreset && !isLut) {
                            savedAt = catalog.revision
                            catalog.save(name, note, template)
                        }
                        chooseTemplate(template, vm.photoInfo.firstOrNull { it.first == "文件名" }?.second.orEmpty(), copy = true)
                    } catch (_: Exception) { localError = invalidTemplateMessage }
                    "presets" -> catalog.items.firstOrNull { it.id == presetChoice }?.let {
                        chooseTemplate(it.template, it.name, copy = false)
                    }
                    "save" -> try {
                        val template = vm.captureEditTemplate(selectedGroups)
                        savedAt = catalog.revision
                        catalog.save(name, note, template)
                    } catch (_: Exception) { localError = invalidTemplateMessage }
                    "rename" -> catalog.items.firstOrNull { it.id == namingId }?.let {
                        savedAt = catalog.revision; catalog.rename(it, name, note)
                    }
                    "targets" -> preview?.let(vm::applyEditTransfer)
                }
            }, enabled = enabled && when (page) {
                "groups" -> selectedGroups.isNotEmpty() && (!saveAsPreset || validName)
                "presets" -> catalog.items.any { it.id == presetChoice }
                "save" -> validName && selectedGroups.isNotEmpty()
                "rename" -> validName
                else -> !loading && preview?.changes?.isNotEmpty() == true
            }, shape = TheiaShapes.control, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).heightIn(min = 48.dp)) {
                Text(when (page) {
                    "groups" -> stringResource(R.string.edit_continue_targets)
                    "presets" -> if (presetChoice == null) "先选择一个配方" else "载入所选配方 · 选择照片"
                    "save", "rename" -> stringResource(R.string.edit_save)
                    else -> stringResource(R.string.edit_apply_count, preview?.changes?.size ?: targetKeys.size)
                })
            }
        }
    }
    deleteId?.let { id -> catalog.items.firstOrNull { it.id == id }?.let { preset ->
        AlertDialog(onDismissRequest = { deleteId = null }, title = { Text(stringResource(R.string.edit_delete_title)) },
            text = { Text(stringResource(R.string.edit_delete_message, preset.name)) },
            confirmButton = { TextButton(onClick = { catalog.delete(id); deleteId = null }) { Text(stringResource(R.string.edit_delete)) } },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text(stringResource(R.string.edit_cancel)) } })
    } }
}

@Composable
private fun groupName(group: EditGroup): String = stringResource(when (group) {
    EditGroup.MATERIAL -> R.string.edit_group_material
    EditGroup.DECODE -> R.string.edit_group_decode
    EditGroup.FILM -> R.string.edit_group_film
    EditGroup.PRINT -> R.string.edit_group_print
    EditGroup.LUT -> R.string.edit_group_lut
    EditGroup.LIGHT -> R.string.edit_group_light
    EditGroup.CURVES -> R.string.edit_group_curves
    EditGroup.COLOR -> R.string.edit_group_color
    EditGroup.VIGNETTE -> R.string.edit_group_vignette
    EditGroup.GEOMETRY -> R.string.edit_group_geometry
    EditGroup.FRAME -> R.string.edit_group_frame
    EditGroup.DATE -> R.string.edit_group_date
})

@Composable
private fun GroupChoice(group: EditGroup, chosen: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val label = groupName(group)
    Row(Modifier.fillMaxWidth().clip(TheiaShapes.control)
        .background(if (chosen) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow)
        .toggleable(chosen, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
        .semantics(mergeDescendants = true) { contentDescription = label }
        .padding(horizontal = 12.dp, vertical = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(when (group) {
            EditGroup.MATERIAL -> Icons.Rounded.LocalMovies
            EditGroup.DECODE -> Icons.Rounded.WbSunny
            EditGroup.FILM -> Icons.Rounded.Grain
            EditGroup.PRINT -> Icons.Rounded.Print
            EditGroup.LUT -> Icons.Rounded.Filter
            EditGroup.LIGHT -> Icons.Rounded.Exposure
            EditGroup.CURVES -> Icons.Rounded.Timeline
            EditGroup.COLOR -> Icons.Rounded.Palette
            EditGroup.VIGNETTE -> Icons.Rounded.Vignette
            EditGroup.GEOMETRY -> Icons.Rounded.Crop
            EditGroup.FRAME -> Icons.Rounded.CropFree
            EditGroup.DATE -> Icons.Rounded.CalendarMonth
        }, null, Modifier.size(20.dp), tint = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium)
        Checkbox(chosen, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun TargetChoice(vm: EditorViewModel, uri: Uri, chosen: Boolean, enabled: Boolean, name: String?, problem: String?, paperName: String?,
                         notices: Set<EditTransferNotice>, unchanged: Boolean, onToggle: () -> Unit) {
    val number = vm.photos.indexOf(uri) + 1
    val label = stringResource(R.string.edit_target_label, number)
    val bitmap = vm.developedPreviews[uri] ?: vm.thumbnails[uri]
    LaunchedEffect(uri) { vm.loadThumbnail(uri) }
    Row(Modifier.fillMaxWidth().clip(TheiaShapes.control)
        .background(if (chosen) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow)
        .toggleable(chosen, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
        .semantics(mergeDescendants = true) { contentDescription = label }
        .padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(52.dp).clip(TheiaShapes.compact).background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
            if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Icon(Icons.Rounded.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(name ?: uri.lastPathSegment ?: label, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (uri == vm.currentUri) Text(stringResource(R.string.edit_current_photo), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary)
            if (problem != null) Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (unchanged) Text(stringResource(R.string.edit_unchanged), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            notices.forEach { notice -> Text(if (notice == EditTransferNotice.PAPER_ADJUSTED)
                stringResource(R.string.edit_paper_adjusted, paperName.orEmpty()) else stringResource(when (notice) {
                EditTransferNotice.RAW_ONLY -> R.string.edit_raw_only
                EditTransferNotice.PAPER_ADJUSTED -> R.string.edit_paper_adjusted
                EditTransferNotice.COLOR_REPLACED -> R.string.edit_replace_color
                EditTransferNotice.CURVES_REPLACED -> R.string.edit_replace_curves
            }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Checkbox(chosen, onCheckedChange = null, enabled = enabled)
    }
}
