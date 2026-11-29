package com.example.pianobot

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File

/** Một trang phổ, đã cắt thành 1-2 ảnh (nửa trên/nửa dưới) để AI đọc rõ từng nốt. */
class SheetPage(val label: String, val tilesB64: List<String>)

object SheetPages {
    const val MAX_PAGES = 15
    private const val WIDTH = 1568

    private fun isPdf(f: File): Boolean = try {
        f.inputStream().use { s -> val h = ByteArray(4); s.read(h) == 4 && String(h, Charsets.ISO_8859_1) == "%PDF" }
    } catch (_: Exception) { false }

    fun load(files: List<File>, progress: (String) -> Unit = {}): List<SheetPage> {
        val pages = ArrayList<SheetPage>()
        for ((fi, f) in files.withIndex()) {
            if (pages.size >= MAX_PAGES) break
            if (isPdf(f)) {
                ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    val r = PdfRenderer(fd)
                    try {
                        for (i in 0 until r.pageCount) {
                            if (pages.size >= MAX_PAGES) break
                            progress("Đang dựng trang PDF ${i + 1}/${r.pageCount}...")
                            r.openPage(i).use { pg ->
                                val h = (pg.height.toFloat() * WIDTH / pg.width).toInt()
                                val bmp = Bitmap.createBitmap(WIDTH, h, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(Color.WHITE)
                                pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                pages.add(SheetPage("tệp ${fi + 1}, trang ${i + 1}", tiles(bmp)))
                            }
                        }
                    } finally { r.close() }
                }
            } else {
                progress("Đang đọc ảnh ${fi + 1}/${files.size}...")
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, bounds)
                if (bounds.outWidth <= 0) throw IllegalArgumentException("Không đọc được ảnh phổ: tệp ${fi + 1}")
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= WIDTH) sample *= 2
                var bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: throw IllegalArgumentException("Không đọc được ảnh phổ: tệp ${fi + 1}")
                if (bmp.width != WIDTH) {
                    val h = (bmp.height.toFloat() * WIDTH / bmp.width).toInt()
                    val scaled = Bitmap.createScaledBitmap(bmp, WIDTH, h, true)
                    if (scaled !== bmp) bmp.recycle()
                    bmp = scaled
                }
                pages.add(SheetPage("ảnh ${fi + 1}", tiles(bmp)))
            }
        }
        if (pages.isEmpty()) throw IllegalArgumentException("Không có trang phổ nào")
        return pages
    }

    /** Trang dọc (cao hơn rộng nhiều) được cắt đôi, có chồng lấn ~10% để không cắt đứt hàng khuông nhạc. */
    private fun tiles(bmp: Bitmap): List<String> {
        val out = ArrayList<String>()
        if (bmp.height > bmp.width * 1.25) {
            val cut = (bmp.height * 0.55).toInt()
            val from2 = (bmp.height * 0.45).toInt()
            out.add(jpeg(Bitmap.createBitmap(bmp, 0, 0, bmp.width, cut)))
            out.add(jpeg(Bitmap.createBitmap(bmp, 0, from2, bmp.width, bmp.height - from2)))
        } else out.add(jpeg(bmp))
        bmp.recycle()
        return out
    }

    private fun jpeg(b: Bitmap): String {
        val bo = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 90, bo)
        return Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)
    }
}
