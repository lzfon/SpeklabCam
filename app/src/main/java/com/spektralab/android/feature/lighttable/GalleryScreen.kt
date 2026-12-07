package com.spektralab.android.feature.lighttable

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.*
import androidx.activity.compose.BackHandler
import com.spektralab.android.R
import androidx.compose.ui.Modifier
import androidx.exifinterface.media.ExifInterface
import com.spektralab.android.feature.editor.EditorViewModel
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ViewingPhoto(
    val key: String,
    val thumbnail: Bitmap?,
    val detail: Bitmap?,
    val name: String,
    val caption: String = "",
    val error: String? = null,
    val wallDetail: Bitmap? = null,
    val canRefine: Boolean = false,
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val sourceFormat: String = "",
    val dateTaken: String = "",
    val focalLength: String = "",
    val aperture: String = "",
    val exposure: String = "",
    val iso: String = "",
    val cameraModel: String = "",
    val appearance: com.spektralab.android.core.model.TableAppearance? = null,
)

private data class ViewingMetadata(val name: String, val width: Int, val height: Int, val format: String,
    val dateTaken: String, val focalLength: String, val aperture: String, val exposure: String,
    val iso: String, val cameraModel: String)

/** One contact sheet, shared by session photos and independent imports. */
@Composable
internal fun GalleryScreen(
    vm: EditorViewModel,
    onImport: () -> Unit,
    onBackToDarkroom: () -> Unit,
    onRemovePhoto: (Uri) -> Unit,
    onEditPhoto: (Uri) -> Unit,
    modifier: Modifier = Modifier,
    canvasState: FilmCanvasState? = null,
    backDescription: String = "返回暗房",
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val keys = remember(vm.photos, vm.viewingPhotos) {
        (vm.photos.map(Uri::toString) + vm.viewingPhotos.map { it.first }).distinct()
    }
    val independent = remember(vm.viewingPhotos) { vm.viewingPhotos.toMap() }
    val metadata by produceState(emptyMap<String, ViewingMetadata>(), keys) {
        val cached = value
        value = withContext(Dispatchers.IO) {
            keys.associateWith { cached[it] ?: readViewingMetadata(context, Uri.parse(it)) }
        }
    }
    val photos = keys.map { key ->
        val uri = Uri.parse(key)
        val developed = vm.developedPreviews[uri]
        val current = if (uri == vm.currentUri) vm.rendered ?: vm.sourceBitmap else null
        val thumb = developed ?: independent[key] ?: vm.thumbnails[uri]
        // 缩略图来自编辑页落盘的效果图：这张已经是调过参数的成品，放大时也沿用效果，
        // 不再去解一张没调过参数的原图顶上，免得缩小看着有效果、一放大又退回原图。
        val effect = developed == null && current == null && vm.isEffectThumbnail(uri)
        ViewingPhoto(
            key = key,
            thumbnail = thumb ?: current ?: vm.galleryPreviews[uri],
            detail = current ?: developed ?: thumb?.takeIf { effect } ?: vm.galleryPreviews[uri] ?: independent[key] ?: thumb,
            name = metadata[key]?.name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "照片",
            error = vm.galleryPreviewErrors[uri],
            // A decoded original must never replace an already-developed edit.
            wallDetail = current ?: developed ?: thumb?.takeIf { effect } ?: vm.galleryPreviews[uri],
            canRefine = current == null && developed == null && !effect,
            sourceWidth = metadata[key]?.width ?: 0,
            sourceHeight = metadata[key]?.height ?: 0,
            sourceFormat = metadata[key]?.format.orEmpty(),
            dateTaken = metadata[key]?.dateTaken.orEmpty(),
            focalLength = metadata[key]?.focalLength.orEmpty(),
            aperture = metadata[key]?.aperture.orEmpty(),
            exposure = metadata[key]?.exposure.orEmpty(),
            iso = metadata[key]?.iso.orEmpty(),
            cameraModel = metadata[key]?.cameraModel.orEmpty(),
            appearance = if (developed != null || effect || uri == vm.currentUri && vm.rendered != null)
                com.spektralab.android.core.model.TableAppearance.EDITED else com.spektralab.android.core.model.TableAppearance.ORIGINAL,
        )
    }
    val projects = vm.lightTableProjects
    val draft = canvasState ?: rememberFilmCanvasState()
    val ui = remember { TableProjectUiState() }
    val project = projects.current
    val shown = if (project == null) photos else projects.canvas.members.map { item ->
        val wallKey = item.source.renderedPreview ?: item.source.preview
        val preview = wallKey?.let { projects.previews[it] }
        val error = projects.sourceErrors[item.id] ?: if (preview == null) context.getString(R.string.table_preview_missing) else null
        ViewingPhoto(item.id, preview, item.source.renderedPreview?.let { projects.details[it] } ?: preview, item.source.name, error.orEmpty(), error = error,
            wallDetail = item.source.renderedPreview?.let { projects.details[it] } ?: preview,
            canRefine = item.source.renderedPreview != null || item.source.preview != null,
            sourceWidth = item.source.pixelWidth, sourceHeight = item.source.pixelHeight, sourceFormat = item.source.format,
            appearance = item.source.appearance)
    }
    fun openOutput() {
        if (vm.busy || vm.isExporting || vm.isBatchExporting || projects.pending) return
        vm.prepareVersionBoundary()
        val state = if (project == null) draft else projects.canvas
        val scene = if (project == null) projects.captureDraft(photos, draft) else state.scene()
        val available = if (project == null) photos.associateBy { it.key } else shown.associateBy { it.key }
        val images = scene.items.mapNotNull { item ->
            val photo = available[if (project == null) item.source.uri else item.id]
            (photo?.wallDetail ?: photo?.detail ?: photo?.thumbnail)?.let { item.id to it }
        }.toMap()
        vm.tableOutput.open(scene, state.exportViewport, state.exportFade,
            project?.name ?: context.getString(R.string.table_output_default_title), images, bind = project == null)
    }
    fun back() = ui.request(projects, onBackToDarkroom)
    BackHandler(enabled = project != null || projects.pending) { back() }
    key(project?.id, projects.generation) { ViewingStand(
        photos = shown,
        importing = vm.isImportingViewingPhotos,
        importCompleted = vm.viewingImportCompleted,
        importTotal = vm.viewingImportTotal,
        actionsEnabled = !vm.busy && !vm.isExporting && !vm.isBatchExporting && !projects.pending,
        onLoadThumbnail = { key ->
            if (project == null) {
                if (key !in independent) vm.loadThumbnail(Uri.parse(key))
            } else projects.canvas.members.firstOrNull { it.id == key }?.source?.let { source ->
                (source.renderedPreview ?: source.preview)?.let(projects::requestPreview)
            }
        },
        onLoadDetail = { key ->
            if (project == null) vm.loadGalleryPreview(Uri.parse(key))
            else projects.canvas.members.firstOrNull { it.id == key }?.source?.let { source ->
                (source.renderedPreview ?: source.preview)?.let(projects::requestDetail)
            }
        },
        onLoadWallDetails = { keys ->
            if (project == null) vm.loadGalleryWallDetails(keys.map(Uri::parse))
            else projects.canvas.members.filter { it.id in keys }.mapNotNull { it.source.renderedPreview ?: it.source.preview }.distinct().take(4).forEach(projects::requestDetail)
        },
        onImport = { if (project == null) onImport() else ui.adding = true },
        onRemove = { if (project == null) onRemovePhoto(Uri.parse(it)) else projects.canvas.remove(it) },
        onEdit = { if (project == null) onEditPhoto(Uri.parse(it)) else projects.editItem(it) { uri -> ui.request(projects) { onEditPhoto(uri) } } },
        onBack = ::back,
        modifier = modifier,
        sharedCanvasState = if (project == null) draft else projects.canvas,
        backDescription=backDescription,
        onPhotoActions = { ui.placement = it },
        onVisibleItems = { if (project != null) projects.visibleItems(it) },
        onProjects = { projects.showProjects() },
        onExport = ::openOutput,
    ) }
    TableProjectPanels(projects, ui, photos, draft, !vm.busy && !vm.isExporting && !vm.isBatchExporting, vm::prepareVersionBoundary)
    TableOutputSheet(vm)
}

private fun readViewingMetadata(context: Context, uri: Uri): ViewingMetadata {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "照片"
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) name = it.getString(0)
        }
    }
    val exif = runCatching {
        context.contentResolver.openInputStream(uri)?.use(::ExifInterface)
    }.getOrNull()
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
    val rotated = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) in setOf(5, 6, 7, 8)
    val width = (if (rotated) bounds.outHeight else bounds.outWidth).coerceAtLeast(0)
    val height = (if (rotated) bounds.outWidth else bounds.outHeight).coerceAtLeast(0)
    val format = name.substringAfterLast('.', "").uppercase(Locale.ROOT).takeIf { it.isNotBlank() }
        ?: bounds.outMimeType?.substringAfter('/')?.uppercase(Locale.ROOT).orEmpty()
    val model = exif?.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
    val focal = exif?.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
        ?.takeIf { it > 0 && it.isFinite() }?.let { String.format(Locale.ROOT, "%.0f mm", it) }.orEmpty()
    val aperture = exif?.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
        ?.takeIf { it > 0 && it.isFinite() }?.let { String.format(Locale.ROOT, "f/%.1f", it) }.orEmpty()
    val exposure = exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
        ?.takeIf { it > 0 && it.isFinite() }?.let { sec ->
            if (sec < 1.0) "1/" + Math.round(1.0 / sec) + " s" else String.format(Locale.ROOT, "%.1f s", sec)
        }.orEmpty()
    val iso = exif?.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)
        ?.takeIf { it > 0 }?.let { "ISO $it" }.orEmpty()
    val dateTaken = (exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
        ?: exif?.getAttribute(ExifInterface.TAG_DATETIME))?.let { raw ->
        runCatching {
            SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.ROOT).apply { isLenient = false }.parse(raw)
        }.getOrNull()?.let { SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.getDefault()).format(it) }
    }.orEmpty()
    return ViewingMetadata(name, width, height, format, dateTaken, focal, aperture, exposure, iso, model)
}
