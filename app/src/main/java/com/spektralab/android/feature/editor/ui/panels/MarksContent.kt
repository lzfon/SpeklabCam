package com.spektralab.android.feature.editor.ui.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.spektralab.android.R
import com.spektralab.android.feature.editor.EditorViewModel
import com.spektralab.android.feature.gallery.FlagToggle
import com.spektralab.android.feature.gallery.LabelChipRow

/** 编辑页「标记」面板：星标 / 色标 / 待删除旗标，三栏紧凑直出，不滚动；与图库共用同一份组织记录。 */
@Composable
internal fun MarksContent(vm: EditorViewModel) {
    LaunchedEffect(vm.currentUri) { vm.refreshMarks() }
    val marks = vm.currentMarks
    val available = vm.marksAvailable

    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // 第一排：星标，点已选星再点一次清成未评级。
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically) {
            for (value in 1..5) {
                IconToggleButton(checked = marks.rating >= value,
                    onCheckedChange = { vm.setMarkRating(value) }, enabled = available,
                    modifier = Modifier.size(40.dp)) {
                    Icon(if (marks.rating >= value) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        stringResource(R.string.library_rating_action, value),
                        tint = if (marks.rating >= value) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f), thickness = .5.dp)

        // 第二排：色标，一行均分不换行，单字短标签。
        LabelChipRow(marks.label, available) { vm.setMarkLabel(it) }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f), thickness = .5.dp)

        // 第三排：待删除旗标，空心＝未标记，实心 error＝已标记。
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlagToggle(marks.flagged, available, stringResource(R.string.library_flagged_action)) {
                vm.setMarkFlagged(!marks.flagged)
            }
            Text(stringResource(R.string.library_filter_flagged), Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium)
        }

        if (!available) {
            Text(stringResource(R.string.library_marks_not_in_library),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
