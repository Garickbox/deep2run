package com.garickbox.deepapk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

internal object DocxRunsAndSvg {
    fun inlineRunsFromTokens(
        tokens: List<HToken>,
        baseSzHalfPt: String? = null,
        forceBold: Boolean = false,
        forceCaps: Boolean = false
    ): String {
        val sb = StringBuilder()
        var b = if (forceBold) 1 else 0
        var itl = 0; var u = 0; var sub = 0; var sup = 0; var fill = 0; var mono = 0
        val stack = mutableListOf<String>()

        fun rPrXml(): String {
            val p = StringBuilder()
            if (b > 0) p.append("<w:b/><w:bCs/>")
            if (itl > 0) p.append("<w:i/><w:iCs/>")
            if (u > 0) p.append("<w:u w:val=\"single\"/>")
            if (sub > 0) p.append("<w:vertAlign w:val=\"subscript\"/>")
            else if (sup > 0) p.append("<w:vertAlign w:val=\"superscript\"/>")
            if (forceCaps) p.append("<w:caps/>")
            if (fill > 0) p.append("<w:highlight w:val=\"yellow\"/>")
            if (mono > 0) {
                p.append("<w:rFonts w:ascii=\"Courier New\" w:hAnsi=\"Courier New\" w:cs=\"Courier New\"/>")
                p.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F4F4F4\"/>")
            }
            if (baseSzHalfPt != null) p.append("<w:sz w:val=\"$baseSzHalfPt\"/><w:szCs w:val=\"$baseSzHalfPt\"/>")
            return if (p.isEmpty()) "" else "<w:rPr>$p</w:rPr>"
        }

        fun pushTag(t: String, attrs: String) {
            stack.add(t)
            when (t) {
                "b", "strong" -> b++
                "i", "em" -> itl++
                "u" -> u++
                "sub" -> sub++
                "sup" -> sup++
                "code", "kbd", "samp", "tt", "pre" -> mono++
                "span" -> if (Regex("\\b(fill|ans)\\b").containsMatchIn(attrs)) {
                    if (attrs.contains("fill")) fill++
                    if (attrs.contains("ans")) b++
                }
            }
        }

        fun popTag(t: String) {
            val idx = stack.lastIndexOf(t)
            if (idx < 0) return
            stack.removeAt(idx)
            when (t) {
                "b", "strong" -> if (b > 0) b--
                "i", "em" -> if (itl > 0) itl--
                "u" -> if (u > 0) u--
                "sub" -> if (sub > 0) sub--
                "sup" -> if (sup > 0) sup--
                "code", "kbd", "samp", "tt", "pre" -> if (mono > 0) mono--
                "span" -> if (fill > 0) fill--
            }
        }

        for (tk in tokens) {
            when (tk) {
                is HToken.Open -> {
                    if (tk.tag == "br") sb.append("<w:r>${rPrXml()}<w:br/></w:r>") else pushTag(tk.tag, tk.attrs)
                }
                is HToken.Close -> popTag(tk.tag)
                is HToken.Text -> {
                    val txt = DocxHtmlHelper.unescapeHtml(tk.text).replace(Regex("[\\r\\n\\t]+"), " ")
                    if (txt.isNotEmpty()) sb.append("<w:r>${rPrXml()}<w:t xml:space=\"preserve\">${DocxHtmlHelper.xmlEsc(txt)}</w:t></w:r>")
                }
                is HToken.Svg -> {}
            }
        }
        return sb.toString()
    }

    suspend fun renderSvgToPng(ctx: Context, svg: String): ByteArray? {
        val wAttr = Regex("\\bwidth=[\"'](\\d+)").find(svg)?.groupValues?.get(1)?.toIntOrNull() ?: 560
        val hAttr = Regex("\\bheight=[\"'](\\d+)").find(svg)?.groupValues?.get(1)?.toIntOrNull() ?: 260
        val w = (wAttr * 2).coerceIn(320, 1200)
        val h = (hAttr * 2).coerceIn(180, 900)
        return withTimeoutOrNull(3500L) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<ByteArray?> { cont ->
                    try {
                        val wv = WebView(ctx)
                        wv.settings.javaScriptEnabled = false
                        wv.setBackgroundColor(android.graphics.Color.WHITE)
                        wv.measure(
                            android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
                            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY)
                        )
                        wv.layout(0, 0, w, h)
                        wv.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                Handler(Looper.getMainLooper()).postDelayed({
                                    if (!cont.isActive) return@postDelayed
                                    try {
                                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                        val c = Canvas(bmp)
                                        c.drawColor(android.graphics.Color.WHITE)
                                        wv.draw(c)
                                        val baos = ByteArrayOutputStream()
                                        bmp.compress(Bitmap.CompressFormat.PNG, 95, baos)
                                        bmp.recycle()
                                        wv.destroy()
                                        cont.resume(baos.toByteArray())
                                    } catch (_: Exception) {
                                        wv.destroy()
                                        cont.resume(null)
                                    }
                                }, 140L)
                            }
                        }
                        val html = "<!DOCTYPE html><html><body style=\"margin:0;padding:8px;background:#fff;display:flex;justify-content:center;align-items:center;\">$svg</body></html>"
                        wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }
    }

    fun inlineDrawingParagraph(imgNum: Int, rId: String, cx: Long = 5400000L, cy: Long = 2600000L): String =
        "<w:p><w:pPr><w:jc w:val=\"center\"/><w:ind w:firstLine=\"0\"/></w:pPr>" +
            "<w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">" +
            "<wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:docPr id=\"$imgNum\" name=\"Img$imgNum\"/>" +
            "<a:graphic xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\">" +
            "<a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">" +
            "<pic:pic xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">" +
            "<pic:nvPicPr><pic:cNvPr id=\"$imgNum\" name=\"Img$imgNum\"/><pic:cNvPicPr/></pic:nvPicPr>" +
            "<pic:blipFill><a:blip r:embed=\"$rId\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
            "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>" +
            "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>" +
            "</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"
}
