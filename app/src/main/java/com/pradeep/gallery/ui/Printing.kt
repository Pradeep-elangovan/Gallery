package com.pradeep.gallery.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import com.pradeep.gallery.data.MediaItem
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Opens Android's print dialog (which also offers "Save as PDF") with one page per photo. */
fun printPhotos(ctx: Context, items: List<MediaItem>) {
    val manager = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager
    val name = if (items.size == 1) items[0].name else "${items.size} photos"
    manager.print("Pin Gallery – $name", PhotoPrintAdapter(ctx.applicationContext, items), null)
}

private class PhotoPrintAdapter(private val ctx: Context, private val items: List<MediaItem>) : PrintDocumentAdapter() {
    private var attrs: PrintAttributes? = null

    override fun onLayout(
        old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal,
        callback: LayoutResultCallback, extras: Bundle?,
    ) {
        attrs = new
        if (cancel.isCanceled) { callback.onLayoutCancelled(); return }
        val info = PrintDocumentInfo.Builder("photos.pdf")
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_PHOTO)
            .setPageCount(items.size)
            .build()
        callback.onLayoutFinished(info, new != old)
    }

    override fun onWrite(
        pages: Array<PageRange>, dest: ParcelFileDescriptor, cancel: CancellationSignal, callback: WriteResultCallback,
    ) {
        // Decoding photos is slow, so do it off the main thread.
        var cancelled = false
        cancel.setOnCancelListener { cancelled = true }
        Thread {
            val size = attrs?.mediaSize ?: PrintAttributes.MediaSize.ISO_A4
            val w = (size.widthMils * 72 / 1000f).roundToInt()
            val h = (size.heightMils * 72 / 1000f).roundToInt()
            val margin = 24f
            val doc = PdfDocument()
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            try {
                items.forEachIndexed { i, item ->
                    if (cancelled) { callback.onWriteCancelled(); return@Thread }
                    var bmp = decode(ctx, item)
                    // Turn landscape photos on portrait pages (and vice versa) so they print as large as possible.
                    if ((bmp.width > bmp.height) != (w > h)) {
                        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(90f) }, true)
                    }
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, i).create())
                    val scale = min((w - 2 * margin) / bmp.width, (h - 2 * margin) / bmp.height)
                    val dw = bmp.width * scale; val dh = bmp.height * scale
                    val l = (w - dw) / 2f; val t = (h - dh) / 2f
                    page.canvas.drawBitmap(bmp, null, RectF(l, t, l + dw, t + dh), paint)
                    doc.finishPage(page)
                }
                FileOutputStream(dest.fileDescriptor).use { doc.writeTo(it) }
                callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                callback.onWriteFailed(e.message)
            } finally {
                doc.close()
            }
        }.start()
    }

    private fun decode(ctx: Context, item: MediaItem): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, item.uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val m = max(info.size.width, info.size.height)
            if (m > 2400) {
                val sc = 2400f / m
                decoder.setTargetSize((info.size.width * sc).roundToInt(), (info.size.height * sc).roundToInt())
            }
        }
}
