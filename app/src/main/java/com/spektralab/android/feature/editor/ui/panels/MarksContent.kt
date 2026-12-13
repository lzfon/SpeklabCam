package com.spektralab.android.feature.editor.ui.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import com.spektralab.android.feature.gallery.FlagChip
import com.spektralab.android.feature.gallery.LabelChipRow

/** 编辑页「标记」面板：星标左对齐、待删 chip 同行靠右，色标一排；紧凑直出，不滚动。 */
@Composable
internal fun MarksContent(vm: EditorViewModel) {
    LaunchedEffect(vm.currentUri) { vm.refreshMarks() }
    val marks = vm.currentMarks
    val available = vm.marksAvailable

    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // 第一排：星标靠左，待删 chip 靠右；点已选星再点一次清成未评级。
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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
            Spacer(Modifier.weight(1f))
            FlagChip(marks.flagged, available, label = stringResource(R.string.library_flagged_short)) {
                vm.setMarkFlagged(!marks.flagged)
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f), thickness = .5.dp)

        // 第二排：色标，一行均分不换行，单字短标签。
        LabelChipRow(marks.label, available) { vm.setMarkLabel(it) }

        if (!available) {
            Text(stringResource(R.string.library_marks_not_in_library),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
