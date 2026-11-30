package com.pradeep.gallery.ui

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.pradeep.gallery.GalleryViewModel
import com.pradeep.gallery.data.MediaItem

/** Share / trash / delete / restore. Destructive actions go through the system confirmation dialog. */
class MediaActions(
    private val ctx: Context,
    private val vm: GalleryViewModel,
    private val scope: CoroutineScope,
    private val notify: (message: String, action: String?, onAction: (() -> Unit)?) -> Unit,
    private val launch: (IntentSender, () -> Unit) -> Unit,
) {
    private fun noun(n: Int) = if (n == 1) "1 item" else "$n items"

    /** Moves to the recycle bin after the system confirmation, then offers an Undo. */
    fun trash(items: List<MediaItem>, onDone: () -> Unit = {}) {
        if (items.isEmpty()) return
        try {
            val sender = MediaStore.createTrashRequest(ctx.contentResolver, items.map { it.uri }, true).intentSender
            launch(sender) {
                vm.onRemoved(items.map { it.id })
                onDone()
                notify("Moved ${noun(items.size)} to the recycle bin", "Undo") { restore(items) }
            }
        } catch (_: Exception) {
            notify("This item can't be deleted from here", null, null)
        }
    }

    fun restore(items: List<MediaItem>, onDone: () -> Unit = {}) {
        if (items.isEmpty()) return
        val sender = MediaStore.createTrashRequest(ctx.contentResolver, items.map { it.uri }, false).intentSender
        launch(sender) { vm.refresh(); onDone(); notify("Restored ${noun(items.size)}", null, null) }
    }

    fun deleteForever(items: List<MediaItem>, onDone: () -> Unit = {}) {
        if (items.isEmpty()) return
        val sender = MediaStore.createDeleteRequest(ctx.contentResolver, items.map { it.uri }).intentSender
        launch(sender) { vm.onRemoved(items.map { it.id }); onDone() }
    }

    /** Shares [items]; when the "remove location" setting is on, JPEG/PNG/WebP photos are shared as GPS-free copies. */
    fun share(items: List<MediaItem>) {
        if (items.isEmpty()) return
        if (!vm.stripLocation.value) {
            send(items, items.map { it.uri })
            return
        }
        scope.launch {
            val uris = withContext(Dispatchers.IO) { items.map { stripped(it) } }
            send(items, uris)
        }
    }

    private fun stripped(item: MediaItem): Uri {
        if (item.isVideo || item.mime !in setOf("image/jpeg", "image/png", "image/webp")) return item.uri
        return try {
            val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
            val f = File(dir, "${item.id}_${item.name}")
            ctx.contentResolver.openInputStream(item.uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                ?: return item.uri
            val exif = ExifInterface(f.absolutePath)
            listOf(
                ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
                ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
                ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
                ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
                ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_AREA_INFORMATION,
            ).forEach { exif.setAttribute(it, null) }
            exif.saveAttributes()
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
        } catch (_: Exception) {
            item.uri
        }
    }

    private fun send(items: List<MediaItem>, uris: List<Uri>) {
        val type = when {
            items.all { it.isVideo } -> "video/*"
            items.none { it.isVideo } -> "image/*"
            else -> "*/*"
        }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_STREAM, uris[0])
                this.type = items[0].mime.ifBlank { type }
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                this.type = type
            }
        }
        intent.clipData = ClipData.newRawUri("media", uris[0]).also { cd ->
            uris.drop(1).forEach { cd.addItem(ClipData.Item(it)) }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(Intent.createChooser(intent, "Share").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    /** Prints photos (videos are skipped) through Android's print dialog, which can also save a PDF. */
    fun print(items: List<MediaItem>) {
        val photos = items.filter { !it.isVideo }
        if (photos.isEmpty()) {
            Toast.makeText(ctx, "Only photos can be printed", Toast.LENGTH_SHORT).show()
            return
        }
        if (photos.size < items.size) Toast.makeText(ctx, "Videos were skipped", Toast.LENGTH_SHORT).show()
        try { printPhotos(ctx, photos) } catch (_: Exception) {
            Toast.makeText(ctx, "Printing isn't available on this device", Toast.LENGTH_SHORT).show()
        }
    }

    fun setAs(item: MediaItem) {
        val intent = Intent(Intent.ACTION_ATTACH_DATA).apply {
            setDataAndType(item.uri, item.mime.ifBlank { "image/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra("mimeType", item.mime.ifBlank { "image/*" })
        }
        start(Intent.createChooser(intent, "Set as"))
    }

    fun edit(item: MediaItem) {
        val intent = Intent(Intent.ACTION_EDIT).apply {
            setDataAndType(item.uri, item.mime.ifBlank { if (item.isVideo) "video/*" else "image/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        start(Intent.createChooser(intent, "Edit with"))
    }

    private fun start(intent: Intent) {
        try {
            ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Toast.makeText(ctx, "No app found to handle this", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
fun rememberActions(vm: GalleryViewModel, snackbar: SnackbarHostState): MediaActions {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) pending?.invoke()
        pending = null
    }
    return remember(ctx, vm) {
        MediaActions(
            ctx, vm, scope,
            notify = { message, action, onAction ->
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val r = snackbar.showSnackbar(message, actionLabel = action, duration = SnackbarDuration.Long)
                    if (r == SnackbarResult.ActionPerformed) onAction?.invoke()
                }
            },
        ) { sender, onOk ->
            pending = onOk
            launcher.launch(IntentSenderRequest.Builder(sender).build())
        }
    }
}
