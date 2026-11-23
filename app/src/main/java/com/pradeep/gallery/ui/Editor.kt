package com.pradeep.gallery.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import coil.imageLoader
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.pradeep.gallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class Crop(val l: Float, val t: Float, val r: Float, val b: Float)
private enum class Handle { NONE, MOVE, TL, TR, BL, BR, L, R, T, B }
private enum class Ratio(val label: String, val value: Float?) {
    FREE("Free", null), SQUARE("1:1", 1f), R43("4:3", 4f / 3f), R34("3:4", 3f / 4f),
    R169("16:9", 16f / 9f), R916("9:16", 9f / 16f)
}

private const val MIN_SIZE = 0.08f
private val FULL = Crop(0f, 0f, 1f, 1f)

private fun decode(ctx: Context, uri: Uri, maxSide: Int): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val m = max(info.size.width, info.size.height)
        if (m > maxSide) {
            val sc = maxSide.toFloat() / m
            decoder.setTargetSize((info.size.width * sc).roundToInt(), (info.size.height * sc).roundToInt())
        }
    }

private fun transform(src: Bitmap, rot: Int, flip: Boolean): Bitmap {
    if (rot == 0 && !flip) return src
    val m = Matrix()
    if (flip) m.postScale(-1f, 1f)
    m.postRotate(rot * 90f)
    return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
}

private fun render(ctx: Context, item: MediaItem, rot: Int, flip: Boolean, crop: Crop): Bitmap {
    val t = transform(decode(ctx, item.uri, 6000), rot, flip)
    val x = (crop.l * t.width).roundToInt().coerceIn(0, t.width - 1)
    val y = (crop.t * t.height).roundToInt().coerceIn(0, t.height - 1)
    val w = ((crop.r - crop.l) * t.width).roundToInt().coerceIn(1, t.width - x)
    val h = ((crop.b - crop.t) * t.height).roundToInt().coerceIn(1, t.height - y)
    return Bitmap.createBitmap(t, x, y, w, h)
}

/** Only JPEG and PNG can be overwritten in their own format. */
private fun canReplace(item: MediaItem) = item.mime == "image/jpeg" || item.mime == "image/png"

/** Overwrites the original file in place (the user already granted write access through the system dialog). */
private fun overwrite(ctx: Context, item: MediaItem, rot: Int, flip: Boolean, crop: Crop): Boolean {
    val out = render(ctx, item, rot, flip, crop)
    val png = item.mime == "image/png"
    return try {
        ctx.contentResolver.openOutputStream(item.uri, "wt")?.use { s ->
            out.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, s)
        } ?: return false
        ctx.imageLoader.memoryCache?.clear()
        true
    } catch (_: Exception) {
        false
    }
}

/** Writes the edited picture as a NEW file next to the library; the original is never touched. */
private fun saveCopy(ctx: Context, item: MediaItem, rot: Int, flip: Boolean, crop: Crop): Boolean {
    val out = render(ctx, item, rot, flip, crop)
    val png = item.mime == "image/png"
    val name = item.name.substringBeforeLast('.') + "_edited_" + (System.currentTimeMillis() % 100000) + if (png) ".png" else ".jpg"
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, if (png) "image/png" else "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PinGallery Edits")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = ctx.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    return try {
        resolver.openOutputStream(uri)?.use { s ->
            out.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, s)
        } ?: throw IllegalStateException("no stream")
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        true
    } catch (_: Exception) {
        resolver.delete(uri, null, null)
        false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(item: MediaItem, onClose: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val source by produceState<Bitmap?>(null, item.uri) {
        value = withContext(Dispatchers.IO) { try { decode(ctx, item.uri, 2048) } catch (_: Exception) { null } }
    }
    var rot by remember { mutableIntStateOf(0) }
    var flip by remember { mutableStateOf(false) }
    var ratio by remember { mutableStateOf(Ratio.FREE) }
    var crop by remember { mutableStateOf(FULL) }
    var saving by remember { mutableStateOf(false) }
    var askSave by remember { mutableStateOf(false) }
    BackHandler { onClose() }

    fun finish(ok: Boolean, okMessage: String) {
        saving = false
        Toast.makeText(ctx, if (ok) okMessage else "Couldn't save", Toast.LENGTH_LONG).show()
        if (ok) onSaved()
    }
    fun doCopy() {
        saving = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { try { saveCopy(ctx, item, rot, flip, crop) } catch (_: Throwable) { false } }
            finish(ok, "Saved a copy in Pictures/PinGallery Edits")
        }
    }
    // Replacing needs the user's permission to modify the original; Android asks for it in its own dialog.
    val writeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            saving = true
            scope.launch {
                val ok = withContext(Dispatchers.IO) { try { overwrite(ctx, item, rot, flip, crop) } catch (_: Throwable) { false } }
                finish(ok, "Original replaced")
            }
        }
    }
    fun doReplace() {
        try {
            val sender = MediaStore.createWriteRequest(ctx.contentResolver, listOf(item.uri)).intentSender
            writeLauncher.launch(IntentSenderRequest.Builder(sender).build())
        } catch (_: Exception) {
            Toast.makeText(ctx, "Can't modify this file", Toast.LENGTH_SHORT).show()
        }
    }

    val bmp = source
    val shown = remember(bmp, rot, flip) { bmp?.let { transform(it, rot, flip) } }

    fun fitRatio(r: Float, w: Int, h: Int): Crop {
        val iw = w.toFloat(); val ih = h.toFloat()
        val (fw, fh) = if (iw / ih > r) (ih * r / iw) to 1f else 1f to (iw / r / ih)
        return Crop((1 - fw) / 2, (1 - fh) / 2, (1 + fw) / 2, (1 + fh) / 2)
    }

    if (askSave) {
        val replaceable = canReplace(item)
        AlertDialog(
            onDismissRequest = { askSave = false },
            title = { Text("Save edit") },
            text = {
                Text(
                    if (replaceable) "Save as a new copy and keep the original, or replace the original? Replacing can't be undone and removes camera details (EXIF) from the file."
                    else "Save as a new copy. Replacing isn't available for this file type, so the original stays as it is."
                )
            },
            confirmButton = { TextButton({ askSave = false; doCopy() }) { Text("Save as copy") } },
            dismissButton = {
                Row {
                    if (replaceable) TextButton({ askSave = false; doReplace() }) { Text("Replace original") }
                    TextButton({ askSave = false }) { Text("Cancel") }
                }
            },
        )
    }

    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text("Rotate / crop") },
                navigationIcon = { IconButton(onClose) { Icon(Icons.Filled.Close, "Cancel") } },
                actions = {
                    TextButton(
                        onClick = { askSave = true },
                        enabled = shown != null && !saving,
                    ) { Text(if (saving) "Saving…" else "Save") }
                },
            )
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (shown == null) {
                    Text(if (bmp == null) "Loading…" else "", color = Color.White)
                } else {
                    CropCanvas(shown, crop, ratio.value, { crop = it })
                }
            }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton({ rot = (rot + 3) % 4; crop = FULL; ratio = Ratio.FREE }) { Icon(Icons.AutoMirrored.Filled.RotateLeft, "Rotate left", tint = Color.White) }
                    IconButton({ rot = (rot + 1) % 4; crop = FULL; ratio = Ratio.FREE }) { Icon(Icons.AutoMirrored.Filled.RotateRight, "Rotate right", tint = Color.White) }
                    IconButton({ flip = !flip; crop = FULL }) { Icon(Icons.Filled.Flip, "Flip", tint = Color.White) }
                    IconButton({ rot = 0; flip = false; ratio = Ratio.FREE; crop = FULL }) { Icon(Icons.Filled.Refresh, "Reset", tint = Color.White) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Ratio.entries.forEach { r ->
                        FilterChip(
                            selected = ratio == r,
                            onClick = {
                                ratio = r
                                val s = shown
                                crop = if (r.value != null && s != null) fitRatio(r.value, s.width, s.height) else FULL
                            },
                            label = { Text(r.label) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CropCanvas(bitmap: Bitmap, crop: Crop, ratio: Float?, onCrop: (Crop) -> Unit) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    var area by remember { mutableStateOf(IntSize.Zero) }
    var handle by remember { mutableStateOf(Handle.NONE) }
    val currentCrop by androidx.compose.runtime.rememberUpdatedState(crop)

    val bw = bitmap.width.toFloat(); val bh = bitmap.height.toFloat()
    val scale = if (area.width == 0) 1f else min(area.width / bw, area.height / bh)
    val iw = bw * scale; val ih = bh * scale
    val ox = (area.width - iw) / 2f; val oy = (area.height - ih) / 2f

    fun corner(fx: Float, fy: Float, mx0: Float, my0: Float): Crop? {
        var mx = mx0.coerceIn(0f, 1f); var my = my0.coerceIn(0f, 1f)
        if (ratio != null) {
            var wf = abs(mx - fx); var hf = wf * bw / (bh * ratio)
            val maxW = if (mx >= fx) 1f - fx else fx
            val maxH = if (my >= fy) 1f - fy else fy
            val down = min(1f, min(maxW / max(wf, 1e-4f), maxH / max(hf, 1e-4f)))
            wf *= down; hf *= down
            mx = if (mx >= fx) fx + wf else fx - wf
            my = if (my >= fy) fy + hf else fy - hf
        }
        val c = Crop(min(fx, mx), min(fy, my), max(fx, mx), max(fy, my))
        return if (c.r - c.l >= MIN_SIZE && c.b - c.t >= MIN_SIZE) c else null
    }

    Canvas(
        Modifier.fillMaxSize()
            .androidx_onSize { area = it }
            .pointerInput(bitmap, ratio, area) {
                detectDragGestures(
                    onDragStart = { p ->
                        val c = currentCrop
                        val l = ox + c.l * iw; val r = ox + c.r * iw; val t = oy + c.t * ih; val b = oy + c.b * ih
                        val tol = 56f
                        fun near(a: Float, bb: Float) = abs(a - bb) < tol
                        handle = when {
                            near(p.x, l) && near(p.y, t) -> Handle.TL
                            near(p.x, r) && near(p.y, t) -> Handle.TR
                            near(p.x, l) && near(p.y, b) -> Handle.BL
                            near(p.x, r) && near(p.y, b) -> Handle.BR
                            ratio == null && near(p.x, l) && p.y in t..b -> Handle.L
                            ratio == null && near(p.x, r) && p.y in t..b -> Handle.R
                            ratio == null && near(p.y, t) && p.x in l..r -> Handle.T
                            ratio == null && near(p.y, b) && p.x in l..r -> Handle.B
                            p.x in l..r && p.y in t..b -> Handle.MOVE
                            else -> Handle.NONE
                        }
                    },
                    onDragEnd = { handle = Handle.NONE },
                    onDragCancel = { handle = Handle.NONE },
                    onDrag = { change, amt ->
                        if (handle == Handle.NONE) return@detectDragGestures
                        change.consume()
                        val c = currentCrop
                        val dx = amt.x / iw; val dy = amt.y / ih
                        val next: Crop? = when (handle) {
                            Handle.MOVE -> {
                                val w = c.r - c.l; val h = c.b - c.t
                                val l = (c.l + dx).coerceIn(0f, 1f - w); val t = (c.t + dy).coerceIn(0f, 1f - h)
                                Crop(l, t, l + w, t + h)
                            }
                            Handle.TL -> corner(c.r, c.b, c.l + dx, c.t + dy)
                            Handle.TR -> corner(c.l, c.b, c.r + dx, c.t + dy)
                            Handle.BL -> corner(c.r, c.t, c.l + dx, c.b + dy)
                            Handle.BR -> corner(c.l, c.t, c.r + dx, c.b + dy)
                            Handle.L -> c.copy(l = (c.l + dx).coerceIn(0f, c.r - MIN_SIZE))
                            Handle.R -> c.copy(r = (c.r + dx).coerceIn(c.l + MIN_SIZE, 1f))
                            Handle.T -> c.copy(t = (c.t + dy).coerceIn(0f, c.b - MIN_SIZE))
                            Handle.B -> c.copy(b = (c.b + dy).coerceIn(c.t + MIN_SIZE, 1f))
                            else -> null
                        }
                        if (next != null) onCrop(next)
                    },
                )
            },
    ) {
        drawImage(image, dstOffset = IntOffset(ox.roundToInt(), oy.roundToInt()), dstSize = IntSize(iw.roundToInt(), ih.roundToInt()))
        val l = ox + crop.l * iw; val r = ox + crop.r * iw; val t = oy + crop.t * ih; val b = oy + crop.b * ih
        val dim = Color.Black.copy(alpha = 0.6f)
        drawRect(dim, Offset(ox, oy), Size(iw, t - oy))
        drawRect(dim, Offset(ox, b), Size(iw, oy + ih - b))
        drawRect(dim, Offset(ox, t), Size(l - ox, b - t))
        drawRect(dim, Offset(r, t), Size(ox + iw - r, b - t))
        drawRect(Color.White, Offset(l, t), Size(r - l, b - t), style = Stroke(2f))
        for (i in 1..2) {
            val gx = l + (r - l) * i / 3f; val gy = t + (b - t) * i / 3f
            drawLine(Color.White.copy(alpha = 0.4f), Offset(gx, t), Offset(gx, b), 1f)
            drawLine(Color.White.copy(alpha = 0.4f), Offset(l, gy), Offset(r, gy), 1f)
        }
        listOf(l to t, r to t, l to b, r to b).forEach { (x, y) -> drawCircle(Color.White, 14f, Offset(x, y)) }
    }
}

private fun Modifier.androidx_onSize(onSize: (IntSize) -> Unit): Modifier =
    this.onSizeChanged(onSize)
