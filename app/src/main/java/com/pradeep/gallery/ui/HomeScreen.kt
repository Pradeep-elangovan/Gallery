package com.pradeep.gallery.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PhotoAlbum
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.pradeep.gallery.GalleryViewModel
import com.pradeep.gallery.data.MediaItem
import com.pradeep.gallery.data.SCOPE_ALL
import com.pradeep.gallery.data.buildAlbums

@Composable
fun HomeScreen(
    vm: GalleryViewModel,
    actions: MediaActions,
    tab: Int,
    onTab: (Int) -> Unit,
    onOpen: (List<MediaItem>, MediaItem, String) -> Unit,
    onAlbum: (Long, String) -> Unit,
    onDuplicates: () -> Unit,
    onMap: () -> Unit,
    onTrash: () -> Unit,
) {
    val items by vm.items.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    var settings by remember { mutableStateOf(false) }
    if (settings) SettingsDialog(vm) { settings = false }
    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, { onTab(0) }, label = { Text("Photos") },
                    icon = { Icon(if (tab == 0) Icons.Filled.Photo else Icons.Outlined.Photo, null) })
                NavigationBarItem(tab == 1, { onTab(1) }, label = { Text("Albums") },
                    icon = { Icon(if (tab == 1) Icons.Filled.PhotoAlbum else Icons.Outlined.PhotoAlbum, null) })
                NavigationBarItem(tab == 2, { onTab(2) }, label = { Text("Favorites") },
                    icon = { Icon(if (tab == 2) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null) })
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad)) {
            when (tab) {
                0 -> GridScreen(
                    vm, actions, "Pin Gallery", items, SCOPE_ALL,
                    onOpen = { list, item -> onOpen(list, item, SCOPE_ALL) },
                    searchable = true, filterable = true,
                    menu = { dismiss ->
                        DropdownMenuItem({ Text("Duplicates") }, { dismiss(); onDuplicates() })
                        DropdownMenuItem({ Text("Map") }, { dismiss(); onMap() })
                        DropdownMenuItem({ Text("Recycle bin") }, { dismiss(); onTrash() })
                        DropdownMenuItem({ Text("Settings") }, { dismiss(); settings = true })
                    },
                )
                1 -> AlbumsTab(vm, items, onAlbum)
                else -> GridScreen(
                    vm, actions, "Favorites", items.filter { it.id in favorites }, "favorites",
                    onOpen = { list, item -> onOpen(list, item, "favorites") },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun AlbumsTab(vm: GalleryViewModel, items: List<MediaItem>, onAlbum: (Long, String) -> Unit) {
    val albumPins by vm.albumPins.collectAsStateWithLifecycle()
    val albums = remember(items, albumPins) {
        val all = buildAlbums(items)
        all.filter { it.bucketId in albumPins }.sortedByDescending { albumPins[it.bucketId] } +
            all.filter { it.bucketId !in albumPins }
    }
    var menuFor by remember { mutableStateOf<Long?>(null) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Albums") })
        if (albums.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No albums") }
        } else {
            LazyVerticalGrid(
                GridCells.Adaptive(150.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            ) {
                items(albums, key = { it.bucketId }) { a ->
                    val pinned = a.bucketId in albumPins
                    Box {
                        Column(Modifier.combinedClickable(
                            onClick = { onAlbum(a.bucketId, a.name) },
                            onLongClick = { menuFor = a.bucketId },
                        )) {
                            Box {
                                AsyncImage(
                                    model = a.cover.uri, contentDescription = a.name, contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)),
                                )
                                if (pinned) {
                                    Icon(
                                        Icons.Filled.PushPin, "Pinned", tint = Color.White,
                                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp)
                                            .background(MaterialTheme.colorScheme.primary, CircleShape).padding(4.dp),
                                    )
                                }
                            }
                            Text(a.name, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                                modifier = Modifier.padding(top = 6.dp))
                            Text("${a.count}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        DropdownMenu(menuFor == a.bucketId, { menuFor = null }) {
                            DropdownMenuItem(
                                text = { Text(if (pinned) "Unpin album" else "Pin album to top") },
                                onClick = { vm.toggleAlbumPin(a.bucketId); menuFor = null },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsDialog(vm: GalleryViewModel, onDismiss: () -> Unit) {
    val strip by vm.stripLocation.collectAsStateWithLifecycle()
    val limit by vm.pinnedLimit.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text("Done") } },
        title = { Text("Settings") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Remove location when sharing")
                        Text("Shares photos without GPS data", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(strip, { vm.setStripLocation(it) })
                }
                Text("Pinned items shown before \"Show all\"", Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.titleSmall)
                listOf(6 to "6", 12 to "12", 24 to "24", 0 to "All").forEach { (v, label) ->
                    Row(Modifier.fillMaxWidth().clickable { vm.setPinnedLimit(v) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(limit == v, { vm.setPinnedLimit(v) })
                        Text(label)
                    }
                }
            }
        },
    )
}
