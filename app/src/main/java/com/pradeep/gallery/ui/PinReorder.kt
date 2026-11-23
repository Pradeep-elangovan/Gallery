package com.pradeep.gallery.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.pradeep.gallery.data.MediaItem

/** Full-screen list where pinned items are dragged by their handle into the order they should appear in the grid. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PinReorderDialog(items: List<MediaItem>, onDone: (List<Long>) -> Unit, onDismiss: () -> Unit) {
    val order = remember { mutableStateListOf<MediaItem>().apply { addAll(items) } }
    val rowH = 72.dp
    val rowPx = with(LocalDensity.current) { rowH.toPx() }
    var dragId by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                TopAppBar(
                    title = { Text("Reorder pinned") },
                    navigationIcon = { IconButton(onDismiss) { Icon(Icons.Filled.Close, "Cancel") } },
                    actions = { TextButton({ onDone(order.map { it.id }) }) { Text("Done") } },
                )
                Text(
                    "Drag the handle to move an item. The top one appears first in the grid.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                LazyColumn(Modifier.fillMaxSize()) {
                    items(order, key = { it.id }) { m ->
                        val dragging = dragId == m.id
                        Row(
                            Modifier.fillMaxWidth().height(rowH)
                                .zIndex(if (dragging) 1f else 0f)
                                .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                                .background(if (dragging) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(
                                m.uri, m.name, Modifier.padding(start = 12.dp).size(56.dp),
                                contentScale = ContentScale.Crop,
                            )
                            Text(m.name, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 1)
                            Icon(
                                Icons.Filled.DragHandle, "Drag to reorder",
                                Modifier.padding(16.dp).pointerInput(m.id) {
                                    detectDragGestures(
                                        onDragStart = { dragId = m.id; dragOffset = 0f },
                                        onDragEnd = { dragId = null; dragOffset = 0f },
                                        onDragCancel = { dragId = null; dragOffset = 0f },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragOffset += amount.y
                                            val cur = order.indexOfFirst { it.id == m.id }
                                            if (dragOffset > rowPx / 2 && cur < order.lastIndex) {
                                                order.add(cur + 1, order.removeAt(cur)); dragOffset -= rowPx
                                            } else if (dragOffset < -rowPx / 2 && cur > 0) {
                                                order.add(cur - 1, order.removeAt(cur)); dragOffset += rowPx
                                            }
                                        },
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
