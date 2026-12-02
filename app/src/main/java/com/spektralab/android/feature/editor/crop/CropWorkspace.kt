package com.spektralab.android.feature.editor.crop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.spektralab.android.core.geometry.computeCenteredCrop
import com.spektralab.android.core.geometry.cropAspectRatio
import com.spektralab.android.core.geometry.cropAspectOptions
import com.spektralab.android.core.geometry.cropRatioMirror
import com.spektralab.android.core.geometry.cropRectFittedToAspect
import com.spektralab.android.core.geometry.overscanGateAspectForCrop
import com.spektralab.android.core.geometry.transposeCropAroundCenter
import com.spektralab.android.feature.editor.EditorViewModel
import com.spektralab.android.ui.components.OptionsDropdown

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun CropWorkspace(vm: EditorViewModel, modifier: Modifier = Modifier) {
    val source = vm.cropWorkspaceBitmap ?: vm.sourceBitmap ?: return
    Column(modifier.background(Color.Black)) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { vm.cancelCrop() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("取消")
            }
            Text("裁剪照片", Modifier.weight(1f), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            TextButton(onClick = { vm.finishCrop() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("完成裁剪", color = MaterialTheme.colorScheme.primary)
            }
        }
        val selection = vm.cropSelection
        // 片边开着时，成片会在裁剪框内部再按画幅门径居中收一刀（见 EditorParams.baseJson）。
        // 朝向跟「框 + 旋转后」的长短边走，和渲染端同一套算法；这里多给一档「门径」可一键吸附。
        val turnsOdd = Math.floorMod(vm.params.quarterTurns, 2) == 1
        val gate = if (vm.params.overscanActive && !vm.params.filmOff)
            overscanGateAspectForCrop(vm.params.overscanFormat, selection[2], selection[3],
                source.width, source.height, vm.params.quarterTurns) else null
        // 吸附发生在源图空间，旋转会把长短边互换，所以这里用换回来的比例。
        val gateFit = gate?.let { if (turnsOdd) 1f / it else it }
        // 横/竖模式：以当前裁剪框的实际宽高比为准（不是按下按钮才初始化），进来就看到当前框是横是竖。
        var portrait by remember {
            mutableStateOf(source.height > 0 && source.width > 0 &&
                selection[3] * source.height > selection[2] * source.width)
        }
        val lockedAspect = if (vm.cropAspect == "门径") gateFit else cropAspectRatio(vm.cropAspect)
        // 片边关掉后「门径」这档就不在选项里了：下拉继续显示「门径」会指向一个选不到的值，退回显示「自定义」。
        val aspectLabel = if (gate == null && vm.cropAspect == "门径") "自定义" else vm.cropAspect
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp, vertical = 12.dp)
                .clip(RoundedCornerShape(12.dp)).background(Color.Black)
                .semantics { contentDescription = "照片预览" },
            contentAlignment = Alignment.Center
        ) {
            CropOverlay(
                bitmap = source,
                cropX = selection[0], cropY = selection[1],
                cropW = selection[2], cropH = selection[3],
                onCropChange = vm::updateCropSelection,
                modifier = Modifier.fillMaxSize(),
                lockedAspect = lockedAspect,
            )
        }
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // 切到另一组比例（横向 4:3/3:2/16:9/2.39:1/1.85:1 ↔ 纵向 3:4/2:3/9:16/1:2.39/1:1.85）。
            // 当前是数值比例就换成它的倒数并重新居中；是「自定义 / 原始」就以框的中心把宽高互换。
            fun applyOrientation(toPortrait: Boolean) {
                if (toPortrait == portrait) return
                portrait = toPortrait
                val mirror = cropRatioMirror(vm.cropAspect)
                val next = if (mirror != null) {
                    vm.cropAspect = mirror
                    computeCenteredCrop(mirror, source.width, source.height)
                } else {
                    vm.cropAspect = "自定义"
                    transposeCropAroundCenter(selection[0], selection[1], selection[2], selection[3],
                        source.width, source.height)
                }
                vm.updateCropSelection(next[0], next[1], next[2], next[3])
            }
            OptionsDropdown(
                "比例", if (gate != null) cropAspectOptions(portrait) + "门径" else cropAspectOptions(portrait),
                aspectLabel, Modifier.weight(1f)
            ) { aspect ->
                if (aspect == "门径" && gate != null && gateFit != null) {
                    // 吸附=在现有框内取门径比例的最大居中框，和成片实际取用的范围一致。
                    portrait = gate < 1f
                    vm.cropAspect = aspect
                    val snap = cropRectFittedToAspect(selection[0], selection[1], selection[2], selection[3],
                        gateFit, source.width, source.height)
                    vm.updateCropSelection(snap[0], snap[1], snap[2], snap[3])
                    return@OptionsDropdown
                }
                cropAspectRatio(aspect)?.let { portrait = it < 1f }
                val crop = if (aspect == "自定义") vm.cropSelection
                    else computeCenteredCrop(aspect, source.width, source.height)
                vm.cropAspect = aspect
                vm.updateCropSelection(crop[0], crop[1], crop[2], crop[3])
            }
            TextButton(onClick = { applyOrientation(false) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("横向", color = if (!portrait) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { applyOrientation(true) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("竖向", color = if (portrait) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { vm.resetCropSelection() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("重置")
            }
        }
        Text(if (gate != null)
                "片边已开：成片在框内按门径 ${"%.2f".format(gate)}:1 居中取用，超出部分会切掉"
            else "拖动框内移动选区，拖动四角调整大小",
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
