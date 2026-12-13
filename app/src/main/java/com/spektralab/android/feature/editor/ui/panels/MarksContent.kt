package com.spektralab.android.feature.editor.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.spektralab.android.R
import com.spektralab.android.core.model.PhotoLabel
import com.spektralab.android.feature.editor.EditorViewModel
import com.spektralab.android.feature.gallery.textResource

/** 编辑页「标记」面板：星标 / 色标 / 待删除软标记，与图库共用同一份组织记录。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MarksContent(vm: EditorViewModel) {
    LaunchedEffect(vm.currentUri) { vm.refreshMarks() }
    val marks = vm.currentMarks
    val available = vm.marksAvailable
    val flaggedAction = stringResource(R.string.library_flagged_action)

    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        // 星级：点第 n 颗记 n 星，再点同一颗清成未评级。
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.library_rating), style = MaterialTheme.typography.titleMedium)
            FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (value in 1..5) {
                    IconToggleButton(checked = marks.rating >= value,
                        onCheckedChange = { vm.setMarkRating(value) }, enabled = available,
                        modifier = Modifier.size(48.dp)) {
                        Icon(if (marks.rating >= value) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            stringResource(R.string.library_rating_action, value),
                            tint = if (marks.rating >= value) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                TextButton(onClick = { vm.setMarkRating(0) }, enabled = available) {
                    Text(stringResource(R.string.library_unrated))
                }
            }
        }

        // 色标：无色标与五色单选。
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.library_color_label), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PhotoLabel.entries.forEach { label ->
                    FilterChip(selected = marks.label == label,
                        onClick = { vm.setMarkLabel(label) }, enabled = available,
                        leadingIcon = { Box(Modifier.size(10.dp).clip(CircleShape).background(label.dotColor())) },
                        label = { Text(stringResource(label.textResource())) },
                        modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        }

        // 待删除：独立激活按钮，只打软标记，不立即删原图、也不隐藏照片。
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.library_flagged), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .clickable(enabled = available, role = Role.Checkbox) { vm.setMarkFlagged(!marks.flagged) }
                .semantics { contentDescription = flaggedAction }
                .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = marks.flagged, onCheckedChange = null)
                Text(flaggedAction, Modifier.weight(1f).padding(start = 12.dp),
                    style = MaterialTheme.typography.bodyMedium)
            }
            Text(stringResource(R.string.library_flagged_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (!available) {
            Text("该照片尚未入库，冲印入库后即可标记星级、色标与待删除",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PhotoLabel.dotColor(): Color = when (this) {
    PhotoLabel.NONE -> MaterialTheme.colorScheme.outline
    PhotoLabel.RED -> Color(0xFFE99D94)
    PhotoLabel.YELLOW -> Color(0xFFE5C679)
    PhotoLabel.GREEN -> Color(0xFF9CBF9A)
    PhotoLabel.BLUE -> Color(0xFF9CB9D6)
    PhotoLabel.PURPLE -> Color(0xFFC3A6D0)
}
