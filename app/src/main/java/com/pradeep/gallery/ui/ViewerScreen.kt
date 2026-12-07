package com.pradeep.gallery.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.text.format.Formatter
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.pradeep.gallery.GalleryViewModel
import com.pradeep.gallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun ViewerScreen(
    vm: GalleryViewModel,
    actions: MediaActions,
    ids: List<Long>,
    startId: Long,
    scope: String,
    onClose: () -> Unit,
    onEdit: (MediaItem) -> Unit,
) {
    val all by vm.items.collectAsStateWithLifecycle()
    val ext by vm.externalItem.collectAsStateWithLifecycle()
    val pins by vm.pins.collectAsStateWithLifecycle()
    val favs by vm.favorites.collectAsStateWithLifecycle()
    val byId = remember(all, ext) { all.associateBy { it.id } + (ext?.let { mapOf(it.id to it) } ?: emptyMap()) }
    val list = remember(ids, byId) { ids.mapNotNull { byId[it] } }

    if (list.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    val pager = rememberPagerState(initialPage = ids.indexOf(startId).coerceAtLeast(0)) { list.size }
    var chrome by remember { mutableStateOf(true) }
    var slideshow by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val current = list[pager.currentPage.coerceIn(0, list.lastIndex)]
    val isPinned = pins.any { it.mediaId == current.id && it.scope == scope }
    val isFav = current.id in favs
    val external = current.id < 0

    // Remember where the person ended up; when the viewer closes, the grid scrolls to that photo.
    val lastSeen = remember { longArrayOf(-1L) }
    lastSeen[0] = current.id
    DisposableEffect(Unit) { onDispose { vm.requestScrollTo(lastSeen[0]) } }

    LaunchedEffect(slideshow, pager.currentPage) {
        if (slideshow) {
            chrome = false
            delay(3000)
            if (list.size < 2) { slideshow = false; return@LaunchedEffect }
            val next = (pager.currentPage + 1) % list.size
            if (list[next].isVideo) { slideshow = false; chrome = true } else pager.animateScrollToPage(next)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { list[it].id }) { page ->
            val item = list[page]
            if (item.isVideo) VideoPage(item, active = pager.currentPage == page, barBelow = chrome)
            else ZoomableImage(item, onTap = { chrome = !chrome; if (slideshow) slideshow = false })
        }

        if (chrome) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(0.65f), Color.Transparent)))
                    .statusBarsPadding(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Text(
                    "${pager.currentPage + 1} / ${list.size}", color = Color.White,
                    modifier = Modifier.weight(1f),
                )
                if (list.size > 1) {
                    IconButton({ slideshow = !slideshow }) {
                        Icon(if (slideshow) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Slideshow", tint = Color.White)
                    }
                }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Color.White) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Share") },
                            leadingIcon = { Icon(Icons.Filled.Share, null) },
                            onClick = { menu = false; actions.share(listOf(current)) },
                        )
                        DropdownMenuItem(
                            text = { Text("Details") },
                            leadingIcon = { Icon(Icons.Filled.Info, null) },
                            onClick = { menu = false; showInfo = true },
                        )
                        DropdownMenuItem(
                            text = { Text("Delete") },
                            leadingIcon = { Icon(Icons.Filled.Delete, null) },
                            onClick = { menu = false; actions.trash(listOf(current)) },
                        )
                        HorizontalDivider()
                        if (!current.isVideo && !external) DropdownMenuItem(
                            text = { Text("Rotate / crop") },
                            onClick = { menu = false; onEdit(current) },
                        )
                        if (!current.isVideo) DropdownMenuItem(
                            text = { Text("Set as wallpaper / contact") },
                            onClick = { menu = false; actions.setAs(current) },
                        )
                        if (!current.isVideo) DropdownMenuItem(
                            text = { Text("Print") },
                            onClick = { menu = false; actions.print(listOf(current)) },
                        )
                        DropdownMenuItem(text = { Text("Edit with…") }, onClick = { menu = false; actions.edit(current) })
                    }
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(0.65f))))
                    .navigationBarsPadding(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceEvenly,
            ) {
                if (!external) {
                    IconButton({ vm.togglePin(listOf(current.id), scope) }) {
                        Icon(if (isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                            if (isPinned) "Unpin" else "Pin", tint = Color.White)
                    }
                    IconButton({ vm.toggleFavorite(listOf(current.id)) }) {
                        Icon(if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            "Favorite", tint = if (isFav) Color(0xFFFF5A7A) else Color.White)
                    }
                }
                // Invisible spacers keep Pin and Favorite exactly where they were; nothing tappable sits near the edges.
                repeat(3) { Spacer(Modifier.size(48.dp)) }
            }
        }
    }

    if (showInfo) DetailsDialog(current) { showInfo = false }
}

@Composable
private fun ZoomableImage(item: MediaItem, onTap: () -> Unit) {
    val ctx = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { box = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val ev = awaitPointerEvent()
                        // Only take over the gesture when pinching or already zoomed, so paging still works at 1x.
                        if (ev.changes.size > 1 || scale > 1f) {
                            val ns = (scale * ev.calculateZoom()).coerceIn(1f, 6f)
                            val pan = ev.calculatePan()
                            val maxX = box.width * (ns - 1) / 2f
                            val maxY = box.height * (ns - 1) / 2f
                            scale = ns
                            offset = Offset(
                                (offset.x + pan.x).coerceIn(-maxX, maxX),
                                (offset.y + pan.y).coerceIn(-maxY, maxY),
                            )
                            ev.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            }
            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
    ) {
        AsyncImage(
            model = ImageRequest.Builder(ctx).data(item.uri).size(2048).build(),
            contentDescription = item.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private val SPEEDS = listOf(0.5f, 1f, 1.5f, 2f)

private fun speedLabel(v: Float) = (if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()) + "x"

/** Swipe up/down on the right half to change volume, on the left half to change brightness. */
private fun attachGestures(view: View, audio: AudioManager, activity: Activity?, hud: (String) -> Unit) {
    val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    var dragging = false
    var vol = 0f
    var bright = 0.5f
    val detector = GestureDetector(view.context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            val start = e1 ?: return false
            if (!dragging) {
                if (abs(dy) < abs(dx) * 1.5f) return false
                dragging = true
                vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                bright = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f
            }
            val delta = dy / view.height.toFloat() // positive when swiping up
            if (start.x > view.width / 2f) {
                vol = (vol + delta * maxVol * 1.5f).coerceIn(0f, maxVol.toFloat())
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, vol.roundToInt(), 0)
                hud("Volume ${(vol / maxVol * 100).roundToInt()}%")
            } else {
                bright = (bright + delta * 1.5f).coerceIn(0.02f, 1f)
                activity?.window?.let { w -> w.attributes = w.attributes.also { it.screenBrightness = bright } }
                hud("Brightness ${(bright * 100).roundToInt()}%")
            }
            return true
        }
    })
    view.setOnTouchListener { _, ev ->
        detector.onTouchEvent(ev)
        val handled = dragging
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) dragging = false
        handled
    }
}

@Composable
private fun VideoPage(item: MediaItem, active: Boolean, barBelow: Boolean) {
    if (!active) {
        AsyncImage(
            model = item.uri, contentDescription = item.name, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().alpha(0.6f),
        )
        return
    }
    val ctx = LocalContext.current
    val activity = remember(ctx) { ctx.findActivity() }
    val audio = remember(ctx) { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(item.uri) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(androidx.media3.common.MediaItem.fromUri(item.uri))
            prepare()
            playWhenReady = true
        }
    }
    var speed by remember(item.uri) { mutableFloatStateOf(1f) }
    var hud by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(hud) { if (hud != null) { delay(900); hud = null } }
    DisposableEffect(player) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_PAUSE) player.pause() }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            player.release()
            activity?.window?.let { w -> w.attributes = w.attributes.also { it.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } }
        }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    this.player = player
                    useController = true
                    attachGestures(this, audio, activity) { hud = it }
                }
            },
            // Keep the player's own seek bar above the viewer's action bar (48dp tall) and the system navigation bar.
            modifier = Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = if (barBelow) 48.dp else 0.dp),
        )
        Text(
            speedLabel(speed), color = Color.White,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp)
                .clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.6f))
                .clickable {
                    speed = SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.size]
                    player.setPlaybackSpeed(speed)
                    hud = "Speed ${speedLabel(speed)}"
                }
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
        hud?.let {
            Text(
                it, color = Color.White,
                modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun DetailsDialog(item: MediaItem, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val extra by produceState<List<Pair<String, String>>>(emptyList(), item.uri) {
        value = withContext(Dispatchers.IO) {
            if (item.isVideo) emptyList() else try {
                ctx.contentResolver.openInputStream(item.uri)?.use { s ->
                    val e = ExifInterface(s)
                    buildList {
                        val cam = listOfNotNull(
                            e.getAttribute(ExifInterface.TAG_MAKE), e.getAttribute(ExifInterface.TAG_MODEL),
                        ).joinToString(" ")
                        if (cam.isNotBlank()) add("Camera" to cam)
                        e.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { add("Aperture" to "f/$it") }
                        e.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.let { add("Exposure" to "${it}s") }
                        e.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)?.let { add("ISO" to it) }
                        e.latLong?.let { add("Location" to "%.5f, %.5f".format(it[0], it[1])) }
                    }
                } ?: emptyList()
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
    val rows = buildList {
        add("Name" to item.name)
        add("Album" to item.bucket)
        add("Date" to DateFormat.getDateTimeInstance().format(Date(item.date)))
        add("Size" to Formatter.formatFileSize(ctx, item.size))
        if (item.width > 0) add("Resolution" to "${item.width} × ${item.height}")
        if (item.isVideo) add("Duration" to fmtDuration(item.durationMs))
        add("Type" to item.mime)
        addAll(extra)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
        title = { Text("Details") },
        text = {
            androidx.compose.foundation.layout.Column {
                rows.forEach { (k, v) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(k, Modifier.weight(0.35f), color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(v, Modifier.weight(0.65f))
                    }
                }
            }
        },
    )
}

