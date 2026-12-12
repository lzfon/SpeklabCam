package com.spektralab.android.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.launch
import com.spektralab.android.AppRoute
import com.spektralab.android.data.tether.NikonTether
import com.spektralab.android.feature.about.AboutScreen
import com.spektralab.android.feature.editor.EditorViewModel
import com.spektralab.android.feature.editor.ui.EditorScreen
import com.spektralab.android.feature.export.ExportTasksScreen
import com.spektralab.android.feature.home.HomeShell
import com.spektralab.android.feature.library.FilmStockScreen
import com.spektralab.android.feature.lighttable.GalleryScreen
import com.spektralab.android.feature.lighttable.ViewingStand
import com.spektralab.android.feature.lighttable.rememberFilmCanvasState
import com.spektralab.android.feature.settings.SettingsController
import com.spektralab.android.feature.settings.SettingsScreen

@Composable
internal fun TheiaRoot(vm: EditorViewModel) {
    val storageError by com.spektralab.android.data.local.EditStore.storageError.collectAsState()
    var route by rememberSaveable { mutableStateOf(AppRoute.Home) }
    var addToHomeSession by rememberSaveable { mutableStateOf(false) }
    var libraryStartsWithPaper by rememberSaveable { mutableStateOf(false) }
    var libraryVisit by rememberSaveable { mutableStateOf(0) }
    var homeStandEditRequest by rememberSaveable { mutableStateOf(0) }
    val screenStates = rememberSaveableStateHolder()
    val viewingCanvasState=rememberFilmCanvasState()
    val mediaLocationContext = LocalContext.current
    var pendingPick by remember { mutableStateOf<(() -> Unit)?>(null) }
    val mediaLocationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // 授予与否都继续打开选择器；授予了才能在导入那一刻读到原片位置。
        val action = pendingPick
        pendingPick = null
        action?.invoke()
    }

    /** 导入前先要「照片位置信息」权限：导入那一刻选择器授权还在，是唯一能读到原片 GPS 的时机。 */
    fun withMediaLocation(action: () -> Unit) {
        if (android.os.Build.VERSION.SDK_INT < 29) {
            // ACCESS_MEDIA_LOCATION 是 API 29 才有的权限。8.x / 9 上问了也只会被拒，
            // 反而白白多弹一次，直接放过去读位置（那些版本读原片本来就带 EXIF）。
            action()
            return
        }
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            mediaLocationContext, android.Manifest.permission.ACCESS_MEDIA_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) action() else {
            pendingPick = action
            mediaLocationPermission.launch(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
        }
    }

    val homeViewingPicker=rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems=24)
    ){uris ->
        if(uris.isNotEmpty()){
            uris.forEach(vm::persistReadPermission)
            vm.loadViewingPhotos(uris)
        }
    }
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 50)
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach(vm::persistReadPermission)
            vm.importPhotos(uris, addToSession = addToHomeSession)
            route = AppRoute.Editor
        }
        addToHomeSession = false
    }

    fun launchPhotoPicker(add: Boolean) {
        addToHomeSession = add
        withMediaLocation { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }

    // ---- 系统相机：拍完把新照片带回暗房，直接按当前配方冲印 ----
    val context = LocalContext.current
    com.spektralab.android.ui.components.UiPrefs.attach(context)
    com.spektralab.android.engine.LutResolver.attach(context)
    val cameraScope = rememberCoroutineScope()
    val settingsController = remember { SettingsController(context.applicationContext, cameraScope) }
    var cameraMinId by rememberSaveable { mutableStateOf(0L) }
    var cameraArmed by rememberSaveable { mutableStateOf(false) }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (!cameraArmed) return@rememberLauncherForActivityResult
        cameraArmed = false
        val bookmark = cameraMinId
        cameraMinId = 0L
        cameraScope.launch {
            // 系统相机写库有延迟，MediaStore 常常要过一两秒才索引到新照片，所以轮询几次再放弃。
            var fresh = emptyList<android.net.Uri>()
            for (attempt in 0 until 6) {
                fresh = scanNewShots(context, bookmark)
                if (fresh.isNotEmpty()) break
                kotlinx.coroutines.delay(700L + attempt * 300L)
            }
            if (fresh.isNotEmpty()) {
                // 相机往往先落 JPG、DNG 晚一两秒才写库；再等一轮把同一次拍摄的 RAW 一起带回来。
                kotlinx.coroutines.delay(1500L)
                fresh = (fresh + scanNewShots(context, bookmark)).distinctBy { it.toString() }
                // 上一张还在冲印时 importPhotos 会被静默丢掉，等引擎空闲再入队。
                var waited = 0
                while ((vm.busy || vm.isExporting || vm.isBatchExporting) && waited < 20) {
                    kotlinx.coroutines.delay(500L)
                    waited++
                }
                // 连拍 RAW 常常还在写就被我们抢来解码，于是弹「文件格式不受支持，或拍摄后文件还没写完」。
                // 现在改成逐张办：先等这张真正落完（probeShot 500ms 一轮、最多 12 轮，磁盘大小连续两轮一致才算写完），再导入这一张，
                // 办完才碰下一张。慢一点没关系，用户要的是别报错。
                fresh.forEach { uri ->
                    vm.persistReadPermission(uri)
                    if (vm.autoModeEnabled) {
                        // 手机出不了同名 RAW+JPG 成对：JPG/RAW 都直接进自动显影链。
                        val (name, isRaw, stable) = probeShot(context, uri)
                        if (stable) vm.onAutoArrive(uri, name, isRaw, fromPhone = true)
                        return@forEach
                    }
                    var settled = false
                    var lastSize = -1L
                    repeat(24) {
                        if (settled) return@repeat
                        val size = runCatching {
                            context.contentResolver.query(
                                uri, arrayOf(android.provider.MediaStore.MediaColumns.SIZE), null, null, null
                            )?.use { c -> if (c.moveToFirst()) c.getInt(0).toLong() else -1L } ?: -1L
                        }.getOrDefault(-1L)
                        if (size > 0L && size == lastSize) settled = true else {
                            lastSize = size
                            kotlinx.coroutines.delay(500L)
                        }
                    }
                    var guard = 0
                    while (!vm.importPhotos(listOf(uri), addToSession = true) && guard < 40) {
                        kotlinx.coroutines.delay(500L); guard++
                    }
                }
                route = AppRoute.Editor
            }
            // 没拍、取消拍摄或照片还没进相册时静默返回，不再弹提示。
        }
    }

    // ---- 尼康联机回传：后台批量送入暗房工作台，不跳编辑页，图库同时保留 ----
    LaunchedEffect(Unit) {
        while (true) {
            val queue = NikonTether.pendingImport.value
            if (queue.isEmpty()) {
                kotlinx.coroutines.delay(600L)
                continue
            }
            // 等同次拍摄的 JPG + NEF 一起落库，再批量入暗房。
            kotlinx.coroutines.delay(1500L)
            val fresh = NikonTether.pendingImport.value.distinct()
            if (fresh.isNotEmpty()) {
                var waited = 0
                while ((vm.busy || vm.isApplyingEdits || vm.isExporting || vm.isBatchExporting) && waited < 40) {
                    kotlinx.coroutines.delay(500L)
                    waited++
                }
                fresh.forEach(vm::persistReadPermission)
                // importPhotos 忙的时候是直接拒收的。上一版不管有没有收都 consumeImport，
                // 等于把这批已经从机身回传的照片从队列里抹掉——工作台与照片图库自然都见不到。
                // 现在只有真启动了才清队列，没启动就留在原地等下一轮。
                // 一张彻底办完再办下一张：一批同时进暗房会互相抢写，机身那边还没落完就解不开 RAW，
                // 现场那句“拍摄后文件还没写完”就是这么来的。等下一张办完再动，慢一点没关系。
                fresh.forEach { uri ->
                    var guard = 0
                    if (vm.autoModeEnabled) {
                        // 自动冲印模式：按同名 RAW+JPG 成对判定；成对 JPG 旁路，单出 JPG/RAW 入链。
                        val (name, isRaw, stable) = probeShot(context, uri)
                        if (!stable) return@forEach // 仍在写盘，留在待导入队列下一轮再判
                        if (vm.onAutoArrive(uri, name, isRaw, fromPhone = false)) {
                            NikonTether.consumeImport(listOf(uri))
                        }
                    } else {
                        while (!vm.importPhotos(listOf(uri), addToSession = true) && guard < 40) {
                            kotlinx.coroutines.delay(500L); guard++
                        }
                        // 自动修图关着也要在照片图库看得到这几张：当场补建图库记录（工作台由上面那句负责）。
                        vm.ensureTetherLibraryRows(listOf(uri))
                        NikonTether.consumeImport(listOf(uri))
                    }
                }
            }
        }
    }

    fun openSystemCamera() {
        cameraMinId = currentMaxImageId(context)
        cameraArmed = true
        val intent = android.content.Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        runCatching { cameraLauncher.launch(intent) }.onFailure {
            cameraArmed = false
            android.widget.Toast.makeText(context, "这台设备没有可用的系统相机", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) openSystemCamera()
        else android.widget.Toast.makeText(context, "需要相册读取权限，才能把刚拍的照片带回暗房", android.widget.Toast.LENGTH_LONG).show()
    }

    fun requestSystemCamera() {
        val permission = if (android.os.Build.VERSION.SDK_INT >= 33)
            android.Manifest.permission.READ_MEDIA_IMAGES else android.Manifest.permission.READ_EXTERNAL_STORAGE
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, permission) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) openSystemCamera() else cameraPermission.launch(permission)
    }

    BackHandler(enabled = route != AppRoute.Home) {
        route = when (route) {
            AppRoute.Home -> AppRoute.Home
            AppRoute.Editor, AppRoute.About, AppRoute.ViewingStand, AppRoute.SavedPhotos,
            AppRoute.ExportTasks, AppRoute.Settings, AppRoute.CameraLink -> AppRoute.Home
            AppRoute.FilmStocks -> AppRoute.Editor
        }
    }

    Box(Modifier.fillMaxSize()) {
        screenStates.SaveableStateProvider(route) {
          when (route) {
            // 首页：底栏三项 + 左右滑入面板，接线细节见 HomeShell。
            AppRoute.Home -> HomeShell(
                vm = vm,
                canvasState = viewingCanvasState,
                onImportPhotos = { launchPhotoPicker(add = false) },
                onAddPhotos = { launchPhotoPicker(add = true) },
                onPickForViewing = {
                    withMediaLocation {
                        homeViewingPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                },
                onEditFromStand = { homeStandEditRequest++; route = AppRoute.Editor },
                onOpenCamera = { requestSystemCamera() },
                onOpenCameraLink = { route = AppRoute.CameraLink },
                onOpenEditor = { route = AppRoute.Editor },
                onOpenAbout = { route = AppRoute.About },
                onOpenTasks = { route = AppRoute.ExportTasks },
                onOpenSettings = { route = AppRoute.Settings },
            )
            AppRoute.SavedPhotos -> {
                com.spektralab.android.feature.gallery.SavedPhotosScreen(
                controller = vm.savedPhotos, enabled = !vm.busy && !vm.isExporting && !vm.isBatchExporting,
                onBack = { route = AppRoute.Home }, onImport = { launchPhotoPicker(false) },
                onOpen = { uri -> if (!vm.requestLibraryOpen(uri)) route = AppRoute.Editor },
                onAddToViewing = { uris -> vm.loadViewingPhotos(uris); route = AppRoute.ViewingStand },
                onAddAllToWorkbench = { uris ->
                    uris.forEach(vm::persistReadPermission)
                    vm.importPhotos(uris, addToSession = true)
                    route = AppRoute.Editor
                },
                projects = vm.lightTableProjects.projects,
                onAddToProject = { uris, project -> vm.lightTableProjects.addUrisToProject(project, uris) },
                onRestore = { session -> vm.restoreWorkbench(session); route = AppRoute.Editor },
                onRelink = vm::relinkWorkbenchSource,
                prepareVersions = vm::prepareVersionBoundary,
                versionInUse = { it in vm.photos || it == vm.currentUri },
                onVersionOpen = { uri -> vm.addPhotos(listOf(uri), openSelected = true); route = AppRoute.Editor },
                )
                com.spektralab.android.ui.components.WorkbenchJoinDialog(
                    request = vm.pendingLibraryOpen,
                    onDismiss = vm::dismissLibraryOpen,
                    onAppend = { vm.resolveLibraryOpen(true); route = AppRoute.Editor },
                    onNewWorkbench = { vm.resolveLibraryOpen(false); route = AppRoute.Editor },
                )
            }
            AppRoute.Editor -> EditorScreen(
                vm = vm,
                onBackHome = { route = AppRoute.Home },
                onOpenFilmStocks = {
                    libraryStartsWithPaper = false; libraryVisit++; route = AppRoute.FilmStocks
                },
                onOpenPaperStocks = {
                    libraryStartsWithPaper = true; libraryVisit++; route = AppRoute.FilmStocks
                },
                viewingCanvasState=viewingCanvasState,
                homeStandEditRequest=homeStandEditRequest,
                onOpenCamera = { requestSystemCamera() },
                onOpenTasks = { route = AppRoute.ExportTasks },
                settingsController = settingsController,
            )
            AppRoute.ViewingStand -> GalleryScreen(
                vm=vm,
                onImport={ withMediaLocation { homeViewingPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } },
                onBackToDarkroom={route=AppRoute.Home},
                onRemovePhoto={uri ->
                    if(vm.viewingPhotos.any{it.first==uri.toString()})vm.removeViewingPhoto(uri.toString())
                    if(uri in vm.photos)vm.removePhotoFromSession(uri)
                },
                onEditPhoto={uri ->
                    val index=vm.photos.indexOf(uri)
                    if(index>=0)vm.selectPhoto(index)else vm.addPhotos(listOf(uri),openSelected=true)
                    homeStandEditRequest++
                    route=AppRoute.Editor
                },
                modifier=Modifier.fillMaxSize(),canvasState=viewingCanvasState,backDescription="返回首页",
            )
            AppRoute.FilmStocks -> key(libraryVisit) {
                FilmStockScreen(vm, onBack = { route = AppRoute.Editor }, startWithPaper = libraryStartsWithPaper)
            }
            AppRoute.CameraLink -> com.spektralab.android.feature.cameralink.CameraLinkScreen(
                vm = vm,
                onBack = { route = AppRoute.Home },
                onOpenEditor = { route = AppRoute.Editor },
            )
            AppRoute.ExportTasks -> ExportTasksScreen(vm, onBack = { route = AppRoute.Home }, modifier = Modifier.fillMaxSize())
            AppRoute.Settings -> SettingsScreen(settingsController, onBack = { route = AppRoute.Home })
            AppRoute.About -> AboutScreen(onBack = { route = AppRoute.Home }, modifier = Modifier.fillMaxSize())
          }
        }

        storageError?.let { message ->
            AlertDialog(onDismissRequest = com.spektralab.android.data.local.EditStore::dismissStorageError,
                title = { Text(androidx.compose.ui.res.stringResource(com.spektralab.android.R.string.photos_save_error)) },
                text = { Text(message) },
                dismissButton = { TextButton(onClick = vm::retrySavedEdit, enabled = !vm.busy && !vm.isExporting && !vm.isBatchExporting) {
                    Text(androidx.compose.ui.res.stringResource(com.spektralab.android.R.string.photos_retry_save))
                } }, confirmButton = { TextButton(onClick = com.spektralab.android.data.local.EditStore::dismissStorageError) {
                    Text(androidx.compose.ui.res.stringResource(com.spektralab.android.R.string.photos_understood))
                } })
        }
        vm.errorMessage?.let { message ->
            AlertDialog(
                onDismissRequest = { vm.dismissError() },
                title = { Text("出错了") },
                text = { Text(message) },
                confirmButton = { TextButton(onClick = { vm.dismissError() }) { Text("确定") } },
            )
        }
    }
    BackHandler(enabled = vm.busy || vm.isExporting || vm.isBatchExporting) { }
}

/** 读文件名、判定是否 RAW，并核对文件大小两次稳定才算落完；stable=false 表示仍在写，本轮跳过下一轮再判。 */
private suspend fun probeShot(context: android.content.Context, uri: android.net.Uri): Triple<String, Boolean, Boolean> =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val name = runCatching {
            context.contentResolver.query(
                uri, arrayOf(android.provider.MediaStore.MediaColumns.DISPLAY_NAME), null, null, null
            )?.use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else uri.lastPathSegment.orEmpty() }
        }.getOrDefault(uri.lastPathSegment.orEmpty()) ?: uri.lastPathSegment.orEmpty()
        // 取磁盘真实字节数（fstat st_size），不读 MediaStore 的 _size 列：ColorOS 写入期间该列刷新滞后，
        // 两轮读到同一个初始值会被误判成“已写完”，实际 DNG 还在后台慢写。
        fun size(): Long = runCatching {
            val afd = context.contentResolver.openAssetFileDescriptor(uri, "r")
            afd?.use { a ->
                val stat = runCatching {
                    android.system.Os.fstat(a.parcelFileDescriptor.fileDescriptor)
                }.getOrNull()
                stat?.st_size?.takeIf { it > 0L }
                    ?: a.declaredLength.takeIf { it >= 0L } ?: -1L
            } ?: -1L
        }.getOrDefault(-1L)
        // 连拍大 RAW（DNG 十几 MB）后台慢写：大小会阶段性停滞，两次相等就放行会抢读到半截。
        // 500ms 一轮、最多 12 轮（约 6 秒），连续两轮磁盘大小一致才算落完；JPG 写得快，一两轮即通过。
        var last = -1L
        var stable = false
        var rounds = 0
        while (rounds < 12) {
            val s = size()
            if (s > 0L && s == last) { stable = true; break }
            last = s
            rounds++
            if (rounds < 12) kotlinx.coroutines.delay(500L)
        }
        val isRaw = if (stable) runCatching {
            com.spektralab.android.engine.RawDecoder.isRaw(context, uri, name)
        }.getOrDefault(false) else false
        Triple(name, isRaw, stable)
    }

/** 系统相机返回后，取比 [afterId] 更新的照片（最多 9 张，跳过本应用自己的导出）。
 *  只收「已写完」的条目：IS_PENDING=0 且大小>0，并读文件头确认不是半截文件，
 *  否则相机还在写 DNG 时抢跑导入会报 "Unsupported file format or not RAW file"。 */
private suspend fun scanNewShots(context: android.content.Context, afterId: Long, limit: Int = 9): List<android.net.Uri> =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val collection = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            android.provider.MediaStore.Images.Media._ID,
            android.provider.MediaStore.Images.Media.RELATIVE_PATH,
        )
        val selection = if (android.os.Build.VERSION.SDK_INT >= 29)
            "${android.provider.MediaStore.Images.Media.IS_PENDING}=0 AND ${android.provider.MediaStore.Images.Media.SIZE}>0"
        else "${android.provider.MediaStore.Images.Media.SIZE}>0"
        val result = mutableListOf<android.net.Uri>()
        runCatching {
            context.contentResolver.query(
                collection, projection, selection, null,
                "${android.provider.MediaStore.Images.Media._ID} DESC"
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(android.provider.MediaStore.Images.Media._ID)
                val pathColumn = cursor.getColumnIndex(android.provider.MediaStore.Images.Media.RELATIVE_PATH)
                while (cursor.moveToNext() && result.size < limit) {
                    val id = cursor.getLong(idColumn)
                    if (id <= afterId) break
                    val path = if (pathColumn >= 0) cursor.getString(pathColumn).orEmpty() else ""
                    // 新目录是 Pictures/Speklab，老目录 Pictures/spektralab 仍要一起排除。
                    val lower = path.lowercase()
                    if (lower.contains("spektralab") || lower.contains("speklab") ||
                        path.contains("Theia")) continue
                    val uri = android.content.ContentUris.withAppendedId(collection, id)
                    if (readableImageHeader(context, uri)) result += uri
                }
            }
        }
        result.reversed()
    }

/** 读前 12 字节确认是完整可读的 JPEG / TIFF(DNG) / PNG / HEIF 头；读不到或全零视为还没写完。 */
private fun readableImageHeader(context: android.content.Context, uri: android.net.Uri): Boolean = runCatching {
    context.contentResolver.openInputStream(uri)?.use { stream ->
        val head = ByteArray(12)
        var read = 0
        while (read < head.size) {
            val n = stream.read(head, read, head.size - read)
            if (n <= 0) break
            read += n
        }
        if (read < 4) return@runCatching false
        val b0 = head[0].toInt() and 0xff; val b1 = head[1].toInt() and 0xff
        val jpeg = b0 == 0xff && b1 == 0xd8
        val tiff = (b0 == 0x49 && b1 == 0x49) || (b0 == 0x4d && b1 == 0x4d)
        val png = b0 == 0x89 && b1 == 0x50
        val heif = read >= 8 && head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
            head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte()
        jpeg || tiff || png || heif
    } ?: false
}.getOrDefault(false)

/** 当前相册里最大的图片 _ID，作为「拍摄前」的书签。 */
private fun currentMaxImageId(context: android.content.Context): Long = runCatching {
    context.contentResolver.query(
        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        arrayOf(android.provider.MediaStore.Images.Media._ID), null, null,
        "${android.provider.MediaStore.Images.Media._ID} DESC"
    )?.use { if (it.moveToFirst()) it.getLong(0) else 0L } ?: 0L
}.getOrDefault(0L)
