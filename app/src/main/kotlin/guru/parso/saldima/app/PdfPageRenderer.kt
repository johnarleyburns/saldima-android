// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri

/**
 * Renders every page of a picked PDF statement to a displayable [Bitmap],
 * via the platform's own `android.graphics.pdf.PdfRenderer` -- the first
 * real usage of it anywhere in this app. This is what replaces
 * pdfbox-android (removed): rendering a page as an image works the same
 * whether the source PDF's text is extractable or not, so a scanned
 * statement needs no special-casing the way text extraction did.
 *
 * Call off the main thread (`Dispatchers.IO`); rendering a multi-page
 * statement is real file and CPU work.
 */
fun renderPdfPages(context: Context, uri: Uri): List<Bitmap> {
    val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
        ?: throw IllegalStateException("Could not open that PDF.")
    return descriptor.use { pfd ->
        PdfRenderer(pfd).use { renderer ->
            (0 until renderer.pageCount).map { index ->
                renderer.openPage(index).use { page ->
                    // PdfRenderer only paints over content pixels, leaving the
                    // rest of a freshly created bitmap transparent -- fill
                    // white first or pages show through as black/transparent.
                    Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888).also { bitmap ->
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
    }
}
