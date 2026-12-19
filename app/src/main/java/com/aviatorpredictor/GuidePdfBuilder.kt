package com.aviatorpredictor

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream

/**
 * Generates the up-to-date 16-page colored ABK AVIATOR PREDICTOR RNGV12 Field Guide PDF
 * directly on-device via Android's vector PdfDocument API.
 */
object GuidePdfBuilder {

    const val VERSION = 20261212_03

    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN_X = 38f
    private const val CONTENT_W = PAGE_W - MARGIN_X * 2f // 519f
    private const val TOTAL_PAGES = 16

    // Palette matching the Field Guide design system
    private val C_NAVY = Color.parseColor("#06151C")
    private val C_NAVY_TEAL = Color.parseColor("#0F3A38")
    private val C_NAVY_DARK = Color.parseColor("#02070D")
    private val C_EM = Color.parseColor("#00B868")
    private val C_EM_BRIGHT = Color.parseColor("#00FF88")
    private val C_EM_DARK = Color.parseColor("#007A45")
    private val C_EM_LIGHT = Color.parseColor("#D9F7E8")
    private val C_AMBER = Color.parseColor("#F59E0B")
    private val C_AMBER_DARK = Color.parseColor("#9A5B00")
    private val C_AMBER_LIGHT = Color.parseColor("#FEF3D6")
    private val C_BLUE = Color.parseColor("#2F8BCA")
    private val C_BLUE_DARK = Color.parseColor("#1B6598")
    private val C_BLUE_LIGHT = Color.parseColor("#E1F0FB")
    private val C_RED = Color.parseColor("#DC3C45")
    private val C_RED_DARK = Color.parseColor("#A3202A")
    private val C_RED_LIGHT = Color.parseColor("#FDE4E5")
    private val C_PUR = Color.parseColor("#7C4DFF")
    private val C_PUR_DARK = Color.parseColor("#5A32D6")
    private val C_PUR_LIGHT = Color.parseColor("#ECE6FF")
    private val C_INK = Color.parseColor("#14232B")
    private val C_MUTE = Color.parseColor("#5B6B73")
    private val C_LINE = Color.parseColor("#DBE4E8")
    private val C_ROW_ALT = Color.parseColor("#F6F9FA")
    private val C_HEADER_TEXT = Color.parseColor("#CFE9DF")
    private val C_MINT_SUB = Color.parseColor("#A9C8BE")

    fun buildPdf(outFile: File) {
        val doc = PdfDocument()
        try {
            drawPage1Cover(doc)
            drawPage2ReadFirst(doc)
            drawPage3HomeScreen(doc)
            drawPage4ReadingGauge(doc)
            drawPage5StepByStep(doc)
            drawPage6TargetTiers(doc)
            drawPage7RecoveryAndBlueTrain(doc)
            drawPage8LocksPipThemes(doc)
            drawPage9SoundNotesBackup(doc)
            drawPage10UnderHood(doc)
            drawPage11EnginesAndSecurity(doc)
            drawPage12StsV2Analysis(doc)
            drawPage13TroubleshootingQuickCard(doc)
            drawPage14LaunchAndInterface(doc)
            drawPage15AppWideNotes(doc)
            drawPage16LastPatterns(doc)
            drawPage17AutomaticTimeZone(doc)

            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { fos -> doc.writeTo(fos) }
        } finally {
            doc.close()
        }
    }

    private fun startPage(doc: PdfDocument, pageNo: Int): Pair<PdfDocument.Page, PageCursor> {
        val info = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create()
        val page = doc.startPage(info)
        val c = page.canvas
        c.drawColor(Color.WHITE)
        return page to PageCursor(c, pageNo)
    }

    private class PageCursor(val c: Canvas, val pageNo: Int) {
        var y = 0f

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        fun tp(
            size: Float,
            color: Int,
            bold: Boolean = false,
            mono: Boolean = false
        ): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = Typeface.create(
                if (mono) Typeface.MONOSPACE else Typeface.SANS_SERIF,
                if (bold) Typeface.BOLD else Typeface.NORMAL
            )
        }

        fun layout(text: CharSequence, paint: TextPaint, width: Float): StaticLayout {
            val w = width.toInt().coerceAtLeast(1)
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, w)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(2.2f, 1.0f)
                .setIncludePad(false)
                .build()
        }

        fun headerFooter(section: String) {
            fillPaint.color = C_NAVY
            c.drawRect(0f, 0f, PAGE_W.toFloat(), 32f, fillPaint)

            val pBrand = tp(8.2f, C_EM_BRIGHT, bold = true)
            val pMid = tp(8.2f, C_HEADER_TEXT, bold = false)
            val pRight = tp(8.2f, C_HEADER_TEXT, bold = true).apply { textAlign = Paint.Align.RIGHT }
            c.drawText("PREDICTOR", MARGIN_X, 19.5f, pBrand)
            val wBrand = pBrand.measureText("PREDICTOR")
            c.drawText(" · FIELD GUIDE", MARGIN_X + wBrand, 19.5f, pMid)
            c.drawText(section, PAGE_W - MARGIN_X, 19.5f, pRight)

            // Footer
            strokePaint.color = C_LINE
            strokePaint.strokeWidth = 0.9f
            c.drawLine(MARGIN_X, 804f, PAGE_W - MARGIN_X, 804f, strokePaint)
            val pFtL = tp(8f, C_MUTE)
            val pFtR = tp(8f, C_MUTE, bold = true).apply { textAlign = Paint.Align.RIGHT }
            c.drawText("ABK AVIATOR PREDICTOR · RNGV12 · Field Guide", MARGIN_X, 820f, pFtL)
            c.drawText("$pageNo / $TOTAL_PAGES", PAGE_W - MARGIN_X, 820f, pFtR)

            y = 50f
        }

        fun titleBlock(kicker: String, title: String) {
            val pk = tp(8.2f, C_EM_DARK, bold = true).apply { letterSpacing = 0.14f }
            c.drawText(kicker.uppercase(), MARGIN_X, y + 8f, pk)
            y += 16f
            val pt = tp(19.5f, C_NAVY, bold = true)
            val sl = layout(title, pt, CONTENT_W)
            c.save()
            c.translate(MARGIN_X, y)
            sl.draw(c)
            c.restore()
            y += sl.height + 10f
        }

        fun sectionHeading(badge: String, badgeBg: Int, title: String) {
            y += 4f
            fillPaint.color = badgeBg
            c.drawCircle(MARGIN_X + 9f, y + 7f, 9f, fillPaint)
            val pb = tp(9.2f, Color.WHITE, bold = true).apply { textAlign = Paint.Align.CENTER }
            c.drawText(badge, MARGIN_X + 9f, y + 10.2f, pb)

            val pt = tp(12.2f, C_NAVY, bold = true)
            c.drawText(title, MARGIN_X + 24f, y + 11f, pt)
            y += 22f
        }

        fun paragraph(text: String, size: Float = 9.5f, color: Int = C_INK, bold: Boolean = false) {
            val p = tp(size, color, bold = bold)
            val sl = layout(text, p, CONTENT_W)
            c.save()
            c.translate(MARGIN_X, y)
            sl.draw(c)
            c.restore()
            y += sl.height + 7f
        }

        fun bullets(items: List<Pair<String, String>>, size: Float = 9.1f) {
            val pLead = tp(size, C_NAVY, bold = true)
            val pBody = tp(size, C_INK)
            for ((title, desc) in items) {
                fillPaint.color = C_EM
                c.drawCircle(MARGIN_X + 5f, y + 5.5f, 2.3f, fillPaint)
                val full = if (title.isNotEmpty()) "$title: $desc" else desc
                val sl = layout(full, pBody, CONTENT_W - 14f)
                c.save()
                c.translate(MARGIN_X + 14f, y)
                sl.draw(c)
                c.restore()
                if (title.isNotEmpty()) {
                    c.drawText("$title:", MARGIN_X + 14f, y + (size * 0.9f), pLead)
                }
                y += sl.height + 5f
            }
            y += 3f
        }

        fun calloutBox(
            bg: Int,
            accent: Int,
            titleColor: Int,
            title: String,
            body: String,
            x: Float = MARGIN_X,
            w: Float = CONTENT_W
        ): Float {
            val pt = tp(8.3f, titleColor, bold = true).apply { letterSpacing = 0.05f }
            val pb = tp(9.0f, C_INK)
            val sl = layout(body, pb, w - 22f)
            val boxH = 26f + sl.height + 10f
            val rect = RectF(x, y, x + w, y + boxH)

            fillPaint.color = bg
            c.drawRoundRect(rect, 7f, 7f, fillPaint)

            // Left accent stripe
            fillPaint.color = accent
            val stripe = RectF(x, y, x + 4.5f, y + boxH)
            c.drawRoundRect(stripe, 3f, 3f, fillPaint)

            c.drawText(title.uppercase(), x + 12f, y + 16f, pt)
            c.save()
            c.translate(x + 12f, y + 23f)
            sl.draw(c)
            c.restore()

            if (x == MARGIN_X && w == CONTENT_W) {
                y += boxH + 8f
            }
            return boxH
        }

        fun twoBoxes(
            left: QuadColorText,
            right: QuadColorText
        ) {
            val gap = 10f
            val colW = (CONTENT_W - gap) / 2f
            val startY = y
            val pb = tp(8.7f, C_INK)
            val sl1 = layout(left.body, pb, colW - 20f)
            val sl2 = layout(right.body, pb, colW - 20f)
            val h = maxOf(sl1.height, sl2.height) + 34f

            drawSizedBox(MARGIN_X, startY, colW, h, left)
            drawSizedBox(MARGIN_X + colW + gap, startY, colW, h, right)
            y = startY + h + 8f
        }

        private fun drawSizedBox(x: Float, top: Float, w: Float, h: Float, b: QuadColorText) {
            fillPaint.color = b.bg
            c.drawRoundRect(RectF(x, top, x + w, top + h), 7f, 7f, fillPaint)
            fillPaint.color = b.accent
            c.drawRoundRect(RectF(x, top, x + 4.5f, top + h), 3f, 3f, fillPaint)
            c.drawText(b.title.uppercase(), x + 11f, top + 15.5f, tp(8.1f, b.titleColor, bold = true))
            val sl = layout(b.body, tp(8.7f, C_INK), w - 20f)
            c.save()
            c.translate(x + 11f, top + 22f)
            sl.draw(c)
            c.restore()
        }

        fun table(
            headers: List<String>,
            rows: List<List<String>>,
            weights: List<Float>,
            pillCol: Int = -1,
            pillColors: List<Int> = emptyList(),
            fontSize: Float = 8.6f
        ) {
            val totalW = weights.sum()
            val colWidths = weights.map { CONTENT_W * (it / totalW) }
            val padX = 7f
            val padY = 5.5f

            // Header row
            val ph = tp(7.8f, Color.parseColor("#E6FFF3"), bold = true)
            val hdrH = 22f
            fillPaint.color = C_NAVY
            c.drawRoundRect(RectF(MARGIN_X, y, MARGIN_X + CONTENT_W, y + hdrH), 4f, 4f, fillPaint)
            var cx = MARGIN_X
            for (i in headers.indices) {
                c.drawText(headers[i].uppercase(), cx + padX, y + 14f, ph)
                cx += colWidths[i]
            }
            y += hdrH

            val pCell = tp(fontSize, C_INK)
            val pPill = tp(7.6f, Color.WHITE, bold = true)

            for ((rIdx, row) in rows.withIndex()) {
                val layouts = mutableListOf<StaticLayout?>()
                var maxTextH = 14f
                for (i in row.indices) {
                    if (i == pillCol) {
                        layouts.add(null)
                    } else {
                        val sl = layout(row[i], pCell, colWidths[i] - padX * 2f)
                        layouts.add(sl)
                        if (sl.height > maxTextH) maxTextH = sl.height.toFloat()
                    }
                }
                val rowH = maxTextH + padY * 2f
                if (rIdx % 2 == 1) {
                    fillPaint.color = C_ROW_ALT
                    c.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_W, y + rowH, fillPaint)
                }

                cx = MARGIN_X
                for (i in row.indices) {
                    if (i == pillCol) {
                        val label = row[i]
                        val bg = pillColors.getOrElse(rIdx) { C_EM }
                        val tw = pPill.measureText(label)
                        val pw = (tw + 14f).coerceAtMost(colWidths[i] - 8f)
                        val pr = RectF(cx + 5f, y + padY - 1f, cx + 5f + pw, y + padY + 14f)
                        fillPaint.color = bg
                        c.drawRoundRect(pr, 8f, 8f, fillPaint)
                        c.drawText(label, pr.left + 7f, pr.top + 10.2f, pPill)
                    } else {
                        val sl = layouts[i] ?: continue
                        c.save()
                        c.translate(cx + padX, y + padY)
                        sl.draw(c)
                        c.restore()
                    }
                    cx += colWidths[i]
                }
                y += rowH
                strokePaint.color = C_LINE
                strokePaint.strokeWidth = 0.7f
                c.drawLine(MARGIN_X, y, MARGIN_X + CONTENT_W, y, strokePaint)
            }
            y += 9f
        }
    }

    private data class QuadColorText(
        val bg: Int,
        val accent: Int,
        val titleColor: Int,
        val title: String,
        val body: String
    )

    // =========================================================================
    // PAGE 1 — COVER
    // =========================================================================
    private fun drawPage1Cover(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 1)
        val c = cur.c

        // Radial dark ocean-emerald cover backdrop
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                PAGE_W / 2f, 300f, 520f,
                intArrayOf(C_NAVY_TEAL, C_NAVY, C_NAVY_DARK),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, PAGE_W.toFloat(), PAGE_H.toFloat(), bgPaint)

        // Top meta line
        val pTopL = cur.tp(8.5f, Color.parseColor("#7FB3A3"), bold = true).apply { letterSpacing = 0.18f }
        val pTopR = cur.tp(8.5f, Color.parseColor("#7FB3A3"), bold = true).apply {
            letterSpacing = 0.18f; textAlign = Paint.Align.RIGHT
        }
        c.drawText("FIELD GUIDE", 46f, 56f, pTopL)
        c.drawText("VERSION RNGV12", PAGE_W - 46f, 56f, pTopR)

        // Vector Orbital Gauge center (cx=297.5, cy=275)
        val gx = PAGE_W / 2f
        val gy = 275f
        val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        // Outer track
        sp.color = Color.argb(45, 0, 255, 136); sp.strokeWidth = 3f
        c.drawCircle(gx, gy, 132f, sp)
        sp.strokeCap = Paint.Cap.ROUND; sp.strokeWidth = 4.5f
        sp.color = C_EM_BRIGHT
        c.drawArc(RectF(gx - 132f, gy - 132f, gx + 132f, gy + 132f), -90f, 95f, false, sp)
        sp.color = Color.parseColor("#AAFF00")
        c.drawArc(RectF(gx - 132f, gy - 132f, gx + 132f, gy + 132f), -135f, 45f, false, sp)

        // Dashed middle track
        sp.color = Color.argb(140, 0, 255, 136); sp.strokeWidth = 1.2f
        sp.pathEffect = DashPathEffect(floatArrayOf(4f, 5f), 0f)
        c.drawCircle(gx, gy, 118f, sp)
        sp.pathEffect = null

        // Inner core fill
        fp.shader = RadialGradient(
            gx, gy - 10f, 102f,
            intArrayOf(Color.argb(90, 0, 255, 136), Color.argb(230, 4, 16, 8)),
            null, Shader.TileMode.CLAMP
        )
        c.drawCircle(gx, gy, 102f, fp)
        fp.shader = null
        sp.color = Color.argb(160, 0, 255, 136); sp.strokeWidth = 1.6f
        c.drawCircle(gx, gy, 102f, sp)

        // Inner ring & arc
        sp.color = Color.argb(105, 0, 255, 136); sp.strokeWidth = 2f
        c.drawCircle(gx, gy, 72f, sp)
        sp.color = Color.parseColor("#B3FFCC"); sp.strokeWidth = 3f
        c.drawArc(RectF(gx - 80f, gy - 80f, gx + 80f, gy + 80f), 32f, 116f, false, sp)

        // Orbit dots
        fp.color = Color.parseColor("#E8FFE8"); c.drawCircle(gx, gy - 88f, 5f, fp)
        fp.color = Color.parseColor("#AAFF00"); c.drawCircle(gx + 68f, gy + 56f, 3.8f, fp)

        // Center multiplier readout + Signal % pill
        val pMult = cur.tp(36f, Color.parseColor("#E8FFE8"), bold = true, mono = true).apply {
            textAlign = Paint.Align.CENTER
        }
        val pArm = cur.tp(9.5f, Color.parseColor("#B3FFCC"), bold = true, mono = true).apply {
            textAlign = Paint.Align.CENTER; letterSpacing = 0.22f
        }
        val pSig = cur.tp(11f, C_EM_BRIGHT, bold = true, mono = true).apply {
            textAlign = Paint.Align.CENTER
        }
        c.drawText("12.40x", gx, gy + 4f, pMult)
        c.drawText("ARMED", gx, gy + 24f, pArm)
        c.drawText("88%", gx, gy + 42f, pSig)

        // Cover Title
        val pH1 = cur.tp(34f, Color.WHITE, bold = true).apply {
            textAlign = Paint.Align.CENTER; letterSpacing = 0.12f
        }
        val pSub = cur.tp(10.5f, C_EM_BRIGHT, bold = true).apply {
            textAlign = Paint.Align.CENTER; letterSpacing = 0.22f
        }
        c.drawText("PREDICTOR", gx, 488f, pH1)
        c.drawText("READING & USING THE GAUGE", gx, 514f, pSub)

        val pTag = cur.tp(10.4f, C_MINT_SUB)
        val coverTag = "A complete colour field guide to the Home screen, ABKRNGV1 & ABKRNGV2 ABK RNGV12 engine modes, Signal % strength, Recovery Hold, Blue Train, Full-App Portrait PiP, Sound System, History Notes and JSON Auto-Backup."
        val slTag = StaticLayout.Builder.obtain(
            coverTag,
            0, coverTag.length, pTag, 380
        ).setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(3f, 1f).build()
        c.save()
        c.translate(gx - 190f, 540f)
        slTag.draw(c)
        c.restore()

        // Feature badges
        val badges = listOf("HOME", "SIGNAL %", "RNGV12", "RECOVERY", "PORTRAIT PiP", "BACKUP")
        val pBadge = cur.tp(7.8f, Color.parseColor("#9FF5CD"), bold = true).apply {
            textAlign = Paint.Align.CENTER
        }
        var bx = 66f
        val by = 696f
        sp.color = Color.argb(120, 0, 255, 136); sp.strokeWidth = 1f
        for (b in badges) {
            val bw = 74f
            c.drawRoundRect(RectF(bx, by, bx + bw, by + 22f), 11f, 11f, sp)
            c.drawText(b, bx + bw / 2f, by + 13.8f, pBadge)
            bx += bw + 6f
        }

        // Bottom 5-color stripe bar
        val barColors = intArrayOf(C_EM, C_BLUE, C_AMBER, C_RED, C_PUR)
        val segW = PAGE_W / 5f
        for (i in 0 until 5) {
            fp.color = barColors[i]
            c.drawRect(i * segW, PAGE_H - 36f, (i + 1) * segW, PAGE_H.toFloat(), fp)
        }

        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 2 — 01 READ THIS FIRST
    // =========================================================================
    private fun drawPage2ReadFirst(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 2)
        cur.headerFooter("01 · READ THIS FIRST")
        cur.titleBlock("Before anything else", "What this app is, and is not")

        cur.calloutBox(
            C_BLUE_LIGHT, C_BLUE, C_BLUE_DARK,
            "Read this guide aloud in the app",
            "Open the Guide tab inside the app and tap READ THIS SECTION at the top of any card. Android Text-to-Speech reads the page word-by-word using your chosen voice, pitch, speed and volume."
        )

        cur.paragraph(
            "ABK AVIATOR PREDICTOR · RNGV12 is a local timing and signal-display tool that works both Online and Offline. You enter a crash time and multiplier, and the app builds a timed chain of signals with an orbital gauge, live Signal % strength, countdown, sounds, haptics and history notes.",
            size = 9.7f
        )

        cur.calloutBox(
            C_RED_LIGHT, C_RED, C_RED_DARK,
            "The honest part",
            "The app is not connected to the Aviator game server and cannot see future live rounds. Every target multiplier is deterministically seeded from your crash time and multiplier through a local PRNG. Aviator rounds are random — past crashes, pink multipliers, Blue Train minutes and recovery patterns do not alter future game odds."
        )

        cur.calloutBox(
            C_EM_LIGHT, C_EM, C_EM_DARK,
            "How to get value from it",
            "Use Predictor as a structured session companion: an accurate clock, timed alert queue, risk/strength guide, custom note log and budget reminder before you place any stake."
        )

        cur.sectionHeading("★", C_EM, "What is inside this 16-page guide")
        cur.table(
            headers = listOf("Pages", "Topic", "Highlights"),
            rows = listOf(
                listOf("Page 3", "Home Screen", "Dynamic Wi-Fi/cell bars, gauge, NEXT & PREVIOUS, inputs 1–3, SHA-256"),
                listOf("Page 4", "Reading the Gauge", "Phases, Signal % (Green/Amber/Red), T-10s countdown & spoken 10s–1s"),
                listOf("Page 5", "Step by Step", "ABKRNGV1 (+2..+10m) & ABKRNGV2 High Spike Reset (6x+, +2..+10m, 60s windows)"),
                listOf("Page 6", "Target Tiers", "Standard 10–20x, Purple 2.00x–9.00x, Boost A/B, Animation (3.5s/7s/12s)"),
                listOf("Page 7", "Hold & Blue Train", "Recovery patterns (~4x/.xx/.01/mirror) & :01/:03/:06/:08"),
                listOf("Pages 8–9", "Settings & Tools", "Locks, Portrait PiP, 20 Fonts, Notes & Backup"),
                listOf("Pages 10–14", "Engine & Security", "ABK RNGV12 formula, HMAC, cut-out card & real-icon splash"),
                listOf("Page 15", "Application-Wide Notes", "Shared intervals, Power / Jackpot minutes, Recovery numbers, random seconds"),
                listOf("Page 16", "Last Patterns Strategy", "Blue / Purple history watch and warning levels")
            ),
            weights = listOf(1.15f, 1.55f, 3.3f),
            pillCol = 0,
            pillColors = listOf(C_EM, C_BLUE, C_AMBER, C_PUR, C_RED, C_NAVY, C_EM_DARK),
            fontSize = 8.4f
        )

        cur.calloutBox(
            C_BLUE_LIGHT, C_BLUE, C_BLUE_DARK,
            "Quick vocabulary",
            "Crash time / multiplier: the ended round you enter.  Signal queue: up to six scheduled signals.  Pink: 10x or higher.  Signal %: green/amber/red timing & tier strength.  Hold: pauses the chain."
        )

        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 3 — 02 THE HOME SCREEN
    // =========================================================================
    private fun drawPage3HomeScreen(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 3)
        cur.headerFooter("02 · THE HOME SCREEN")
        cur.titleBlock("Know your controls", "The Home screen at a glance")

        cur.bullets(
            listOf(
                "1 · Header Icon & Network Status" to "Shows the black-backed Aviator app icon badge beside Online/Offline status with live dynamic Wi-Fi arcs or 1–4 cellular bars and carrier name, verified by a real HTTPS probe. All features work offline too.",
                "2 · Date & Live Clock" to "The current local date (for example, TUE 15 DEC 2026) appears directly above the live clock. Both update from your device time; keep phone time set to automatic.",
                "3 · Orbital Gauge & Signal %" to "Displays the target multiplier, current phase, pulsating colored Signal % strength (Green / Amber / Red) and live MM:SS countdown inside the selected theme palette.",
                "4 · Risk Tier Tag" to "Shows half of the signal multiplier inside the gauge (e.g. 1.00x shows 0.50x, 140.90x shows 70.45x) as a cash-out target. Green below 5x, amber 5x–9.99x, red 10x and up.",
                "5 · Status Boxes" to "SYSTEM (IDLE / ACQUIRED / HOLD), NEXT (clock time of the next signal), PREVIOUS (below NEXT — tracks recorded crash times and fired signal times), UPDATE (WAITING / READY / STOP).",
                "6 · History Chips & Fingerprint" to "Horizontally scrollable recent fired multipliers (tap any chip to inspect its time) above the full 64-character SHA-256 chain fingerprint.",
                "7 · GET PREDICTION & Inputs 1–3" to "GET PREDICTION plays one quick standalone scan (2.00x–9.00x) and adds it to History Chips without modifying your inputs or chain. Enter 1 · Crash Time (HH:MM:SS), 2 · Multiplier (1.00x–999,999.99x), and optional 3 · Recovery value, then tap GENERATE SIGNAL to build the timed chain or ARM RECOVERY to enable Hold."
            ),
            size = 9.0f
        )

        cur.calloutBox(
            C_EM_LIGHT, C_EM, C_EM_DARK,
            "ABK RNGV12 · ABKRNGV1 & ABKRNGV2 modes",
            "Switch between ABKRNGV1 (Auto: +2, +4, +5, +7, +9, +10m targets for 1–6 signals) and ABKRNGV2 (Manual · High Spike Reset: 6.00x+ -> 6 x 60s windows at +2, +3, +5, +7, +9, +10m; each window also shows a seeded possible result of 1.50x–5.00x on the radar). Both discard past times and assign one unbiased random second 00–59 per signal (Page 11)."
        )

        cur.twoBoxes(
            QuadColorText(
                C_AMBER_LIGHT, C_AMBER, C_AMBER_DARK,
                "Blue Train banner",
                "During caution minutes (:01, :03, :06, :08 series), a pulsing banner warns: BLUE TRAIN · :MM · be careful."
            ),
            QuadColorText(
                C_BLUE_LIGHT, C_BLUE, C_BLUE_DARK,
                "Edge-to-Edge & Navigation",
                "Transparent bottom bar switches between HOME, SETTINGS and GUIDE with tactile icon scale feedback."
            )
        )

        cur.twoBoxes(
            QuadColorText(
                C_EM_LIGHT, C_EM, C_EM_DARK,
                "Purple Pink Jackpot banner (be ready)",
                "Every minute that is not Blue Train (ending 0, 2, 4, 5, 7, 9) shows PURPLE PINK JACKPOT · :MM · be ready, exactly like the Blue Train banner."
            ),
            QuadColorText(
                C_BLUE_LIGHT, C_BLUE, C_BLUE_DARK,
                "HUGE JP calculator",
                "At the bottom of Predictor: enter the Huge JP crash time and multiplier (20x or more), pick +1 to +12 hours (default +5) and tap CALCULATE TIME. Same ABK RNGV12 engine: exact time (random seconds) and Blue / Purple Pink Jackpot minute."
            )
        )

        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 4 — 03 READING THE GAUGE & SIGNAL %
    // =========================================================================
    private fun drawPage4ReadingGauge(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 4)
        cur.headerFooter("03 · READING THE GAUGE")
        cur.titleBlock("Phases & Signal % Strength", "Phases, Signal % colours and timing rules")

        cur.sectionHeading("1", C_EM, "Signal % Strength indicator (pulsing inside the radar)")
        cur.table(
            headers = listOf("Colour Band", "Range", "Meaning"),
            rows = listOf(
                listOf("GREEN", "70% – 99%", "Fresh crash input (<10m), strong multiplier tier (Purple/10x+/Boost) & clear non-Blue-Train window."),
                listOf("AMBER", "40% – 69%", "Moderate alignment, older input, low base multiplier, or Blue Train caution minute active."),
                listOf("RED", "0% – 39%", "Standby (0%), expired/stale timing, or Recovery Hold (STOP) active.")
            ),
            weights = listOf(1.1f, 1.0f, 3.9f),
            pillCol = 0,
            pillColors = listOf(C_EM, C_AMBER, C_RED),
            fontSize = 8.5f
        )

        cur.sectionHeading("2", C_BLUE, "Gauge phase labels")
        cur.table(
            headers = listOf("Phase", "Meaning"),
            rows = listOf(
                listOf("STANDBY", "Nothing armed yet. The gauge rings orbit at idle speed."),
                listOf("ENTER TIME", "Crash time field is empty. Enter HH:MM:SS in Input 1."),
                listOf("ARMED / RESULT", "Chain built and locked; live countdown running to the pending signal."),
                listOf("JACKPOT READY", "Pending target is 20x or higher. Plays 6-note fanfare when triggered."),
                listOf("WAIT · PATTERN AHEAD", "Recovery Hold active. Center shows STOP until a new chain is generated."),
                listOf("EXPIRED", "First target timestamp already passed. Enter a fresher crash time.")
            ),
            weights = listOf(1.8f, 4.2f),
            pillCol = 0,
            pillColors = listOf(C_NAVY, C_AMBER, C_EM, C_PUR, C_RED, C_RED_DARK),
            fontSize = 8.4f
        )

        cur.sectionHeading("3", C_AMBER, "T-10s countdown & fire window")
        cur.twoBoxes(
            QuadColorText(
                C_AMBER_LIGHT, C_AMBER, C_AMBER_DARK,
                "T-10s Warning & Spoken 10s–1s",
                "Ten seconds before a target fires, the app vibrates, logs PRE_SIGNAL_T-10s, plays countdown pings every second (10s–1s), and speaks each second from 10 down to 1."
            ),
            QuadColorText(
                C_EM_LIGHT, C_EM, C_EM_DARK,
                "10s Trigger Window",
                "Signals trigger within 10s of their scheduled timestamp and log to History & PREVIOUS. Older missed slots are skipped cleanly."
            )
        )

        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 5 — 04 STEP BY STEP
    // =========================================================================
    private fun drawPage5StepByStep(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 5)
        cur.headerFooter("04 · USING IT STEP BY STEP")
        cur.titleBlock("A clean session", "From crash to countdown in six steps")

        cur.table(
            headers = listOf("#", "Step", "What to do"),
            rows = listOf(
                listOf("1", "Set limits", "Decide your budget and stop-time before opening the game. In Settings, switch ABK RNGV12 between ABKRNGV1 or ABKRNGV2 and pick signal count (1–6)."),
                listOf("2", "Note a crash", "Record the exact clock time (HH:MM:SS) and final crash multiplier of a completed round."),
                listOf("3", "Enter quickly", "Type time into Input 1 and multiplier into Input 2 soon after the round ends."),
                listOf("4", "Recovery (opt.)", "If you spotted a ~4x, .xx, .01/.10 or mirror crash, enter it in Input 3."),
                listOf("5", "Generate", "Tap GENERATE SIGNAL to lock the selected ABK RNGV12 intervals to absolute clock timestamps (separate from GET PREDICTION)."),
                listOf("6", "Track & Note", "Follow NEXT, PREVIOUS, Signal % and T-10s alerts. Attach custom notes in Settings → Signal History Log.")
            ),
            weights = listOf(0.55f, 1.35f, 4.1f),
            pillCol = 0,
            pillColors = listOf(C_EM, C_BLUE, C_AMBER, C_PUR, C_EM_DARK, C_RED),
            fontSize = 8.6f
        )

        cur.sectionHeading("★", C_BLUE, "ABK RNGV12 · ABKRNGV1 & ABKRNGV2 intervals")
        cur.calloutBox(
            C_BLUE_LIGHT, C_BLUE, C_BLUE_DARK,
            "ABKRNGV1 Auto vs ABKRNGV2 High Spike Reset Method",
            "ABKRNGV1 uses +2, +4, +5, +7, +9, +10m with seeded multipliers. ABKRNGV2 (High Spike Reset) requires 6.00x+ and uses [2, 3, 5, 7, 9, 10]: Signals 1–6 output six 60-second time windows at +2, +3, +5, +7, +9, +10m from pink crash time with no multiplier. Both accept HH:MM:SS or HH:MM."
        )

        // Visual timeline strip
        val labels = listOf("Crash" to "T(0)", "V1 +2/+4m" to "V2 +2/+3m", "V1 +5/+7m" to "V2 +5/+7m", "V1 +9/+10m" to "V2 +9/+10m")
        val colors = intArrayOf(C_NAVY, C_BLUE, C_AMBER, C_EM)
        val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(MARGIN_X, 0f, PAGE_W - MARGIN_X, 0f, C_RED, C_EM, Shader.TileMode.CLAMP)
            strokeWidth = 3f
        }
        val ly = cur.y + 18f
        cur.c.drawLine(MARGIN_X + 26f, ly, PAGE_W - MARGIN_X - 26f, ly, lp)
        val fp = Paint(Paint.ANTI_ALIAS_FLAG)
        val pTop = cur.tp(8.5f, C_NAVY, bold = true).apply { textAlign = Paint.Align.CENTER }
        val pSub = cur.tp(7.5f, C_MUTE).apply { textAlign = Paint.Align.CENTER }
        val stepW = (CONTENT_W - 52f) / 3f
        for (i in labels.indices) {
            val px = MARGIN_X + 26f + i * stepW
            fp.color = Color.WHITE; cur.c.drawCircle(px, ly, 8.5f, fp)
            fp.color = colors[i]; cur.c.drawCircle(px, ly, 6.5f, fp)
            pTop.color = colors[i]
            cur.c.drawText(labels[i].first, px, ly + 19f, pTop)
            cur.c.drawText(labels[i].second, px, ly + 30f, pSub)
        }
        cur.y += 62f

        cur.calloutBox(
            C_RED_LIGHT, C_RED, C_RED_DARK,
            "Avoid stale crash times",
            "If you enter a crash time whose first target is already in the past, the run expires cleanly instead of rolling into tomorrow. Only crashes slightly ahead of midnight (>2m ahead) are treated as yesterday."
        )

        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 6 — 05 TARGET TIERS
    // =========================================================================
    private fun drawPage6TargetTiers(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 6)
        cur.headerFooter("05 · TARGET TIERS")
        cur.titleBlock("What multiplier goes where", "Target tiers, Boost A/B & sensitivity")

        cur.paragraph("The multiplier you enter in Input 2 selects which numeric band the local PRNG draws each signal target from:")

        cur.table(
            headers = listOf("Tier", "Your multiplier", "Applies to", "Target range"),
            rows = listOf(
                listOf("STANDARD", "Other values (<5.00x or >=10.00x non-boost)", "All signals", "10x – 20x"),
                listOf("PURPLE PATH", "5.00x to below 10.00x", "All signals", "2.00x – 9.00x"),
                listOf("BOOST A", "Within <0.4 of 10, 14, or 16", "+5, +7, +9, +10m", "30x – 70x"),
                listOf("BOOST B", "Within <0.4 of 11, 17, or 23", "+7, +9, +10m", "78x – 151x")
            ),
            weights = listOf(1.25f, 2.25f, 1.3f, 1.0f),
            pillCol = 0,
            pillColors = listOf(C_EM, C_PUR, C_BLUE, C_AMBER),
            fontSize = 8.5f
        )

        cur.calloutBox(
            C_BLUE_LIGHT, C_BLUE, C_BLUE_DARK,
            "Animation Duration & Refresh Tuning",
            "Gauge animation: <20x plays 3.5s · 20x–49.99x plays 7s · >=50x plays 12s · GET PREDICTION runs 1.9s (2.00x–9.00x). In Settings -> Live Signal Refresh Tuning, pick polling speed (50–500ms). Boost A/B require <0.4 distance and eligible intervals."
        )

        cur.sectionHeading("★", C_PUR, "Jackpot signals (20x or higher)")
        cur.twoBoxes(
            QuadColorText(
                C_PUR_LIGHT, C_PUR, C_PUR_DARK,
                "Jackpot visual & audio cues",
                "Any target >= 20.00x lights the gauge halo, displays 10x+ Risk, and plays the 6-note Jackpot Fanfare + triple haptic pulse."
            ),
            QuadColorText(
                C_EM_LIGHT, C_EM, C_EM_DARK,
                "Worked Boost A & B example (ABKRNGV1)",
                "ABKRNGV1: 14.00x Boost A hits +5,+7,+9,+10m (30–70x); 11.00x Boost B hits +7,+9,+10m (78–151x). In ABKRNGV2 (High Spike Reset, 6.00x+), all 6 outputs are 60s time windows only (+2,+3,+5,+7,+9,+10m) with no multiplier."
            )
        )

        cur.calloutBox(
            C_RED_LIGHT, C_RED, C_RED_DARK,
            "Reading high targets responsibly",
            "Targets like 35x or 110x are synthetic numbers drawn from the tier range above. Decide your personal cash-out point before the round begins."
        )

        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 7 — 06 RECOVERY HOLD & BLUE TRAIN
    // =========================================================================
    private fun drawPage7RecoveryAndBlueTrain(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 7)
        cur.headerFooter("06 · RECOVERY HOLD & BLUE TRAIN")
        cur.titleBlock("Caution features", "Recovery Hold and Blue Train minutes")

        cur.sectionHeading("R", C_RED, "Recovery Hold (WAIT · PATTERN AHEAD)")
        cur.paragraph("Enter any recovery multiplier (1.00x+) in Input 3 and tap ARM RECOVERY. The active chain clears immediately, the center shows STOP, Signal % drops to Red (18%), and the hold persists across app restarts until you generate a new chain.")

        cur.table(
            headers = listOf("Recognised Recovery Pattern", "Examples", "Log Tag"),
            rows = listOf(
                listOf("About 4x (within ±0.15)", "3.85 · 4.00 · 4.15", "RECOVERY_CONFIRMED"),
                listOf("Repeated decimal digits (.xx)", "1.11 · 2.22 · 5.77", "RECOVERY_CONFIRMED"),
                listOf("Decimals ending .01 or .10", "3.01 · 7.10", "RECOVERY_CONFIRMED"),
                listOf("Mirror digits", "1.21 · 2.12 · 101.50", "RECOVERY_CONFIRMED"),
                listOf("Any other manual hold value", "1.50 · 6.40", "RECOVERY_SET")
            ),
            weights = listOf(2.3f, 1.9f, 1.8f),
            pillCol = 2,
            pillColors = listOf(C_RED, C_RED, C_RED, C_RED, C_AMBER),
            fontSize = 8.4f
        )

        cur.calloutBox(
            C_RED_LIGHT, C_RED, C_RED_DARK,
            "To resume after hold",
            "Enter a new crash time and multiplier and tap GENERATE SIGNAL. Generating a fresh chain automatically clears Recovery Hold."
        )

        cur.sectionHeading("B", C_BLUE, "Blue Train caution minutes")
        cur.table(
            headers = listOf("Series", "Clock Minutes (repeat every 10 minutes)"),
            rows = listOf(
                listOf(":01 series", "01 · 11 · 21 · 31 · 41 · 51"),
                listOf(":03 series", "03 · 13 · 23 · 33 · 43 · 53"),
                listOf(":06 series", "06 · 16 · 26 · 36 · 46 · 56"),
                listOf(":08 series", "08 · 18 · 28 · 38 · 48 · 58")
            ),
            weights = listOf(1.6f, 4.4f),
            pillCol = 0,
            pillColors = listOf(C_BLUE, C_BLUE, C_BLUE, C_BLUE),
            fontSize = 8.6f
        )

        cur.calloutBox(
            C_BLUE_LIGHT, C_BLUE, C_BLUE_DARK,
            "Blue Train alert behaviour",
            "When the clock hits any series minute above, a pulsing banner appears and (if enabled) plays a chime, vibration, voice warning and notification once per minute number per session."
        )

        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 8 — 07 LOCKS, PORTRAIT PiP, 20 FONTS & 10 THEMES
    // =========================================================================
    private fun drawPage8LocksPipThemes(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 8)
        cur.headerFooter("07 · LOCKS, PiP, FONTS & THEMES")
        cur.titleBlock("Make it yours", "Locks, Portrait PiP, 20 fonts & 10 themes")

        cur.sectionHeading("1", C_NAVY, "Two separate security gates")
        cur.table(
            headers = listOf("Setup", "Behaviour on launch / background return"),
            rows = listOf(
                listOf("ID ONLY", "Enter your device-bound Predictor ID (or Master ID ABKRNMLV)."),
                listOf("PHONE ONLY", "Unlocks directly via Android PIN, pattern, password or biometrics."),
                listOf("BOTH", "Step 1: ID Number lock, followed by Step 2: Android screen lock."),
                listOf("NEITHER", "Opens directly without a lock gate.")
            ),
            weights = listOf(1.5f, 4.5f),
            pillCol = 0,
            pillColors = listOf(C_BLUE, C_PUR, C_EM, C_NAVY),
            fontSize = 8.4f
        )

        cur.twoBoxes(
            QuadColorText(
                C_BLUE_LIGHT, C_BLUE, C_BLUE_DARK,
                "Full-App Portrait PiP",
                "Tap FLOAT IN PIP (or enable Auto-Enter PiP on leave) to float the complete 9:16 portrait UI — live gauge, Signal %, NEXT/PREVIOUS, countdown and controls — steady and flicker-free inside the PiP window."
            ),
            QuadColorText(
                C_AMBER_LIGHT, C_AMBER, C_AMBER_DARK,
                "Auto-Lock & Double Exit",
                "Choose Immediate, 1m, 5m, 15m or 30m background lock delay. PiP floating mode stays unlocked until closed; Double Exit prevents accidental back-button closes."
            )
        )

        cur.sectionHeading("2", C_PUR, "Edge-to-Edge Cyber-Samurai Backdrop & 10 Palettes")
        cur.paragraph("All 10 palettes (Crimson, Neon, Emerald*, Gold, Amethyst, Cobalt, Light, Graphite, Slate, Sunset) render edge-to-edge over the darkened cyber-samurai photo for high UI text contrast, dynamically re-tinting the orbital gauge, cards, bottom nav pill and launch screen.")

        // 10 color swatch grid
        val themes = listOf(
            "Crimson" to Color.parseColor("#FF1744"),
            "Neon" to Color.parseColor("#00E5FF"),
            "Emerald*" to Color.parseColor("#00FF88"),
            "Gold" to Color.parseColor("#FFC107"),
            "Amethyst" to Color.parseColor("#B347FF"),
            "Cobalt" to Color.parseColor("#29B6F6"),
            "Light" to Color.parseColor("#35A9FF"),
            "Graphite" to Color.parseColor("#64748B"),
            "Slate" to Color.parseColor("#80CBC4"),
            "Sunset" to Color.parseColor("#FF7A1A")
        )
        val fp = Paint(Paint.ANTI_ALIAS_FLAG)
        val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = C_LINE; strokeWidth = 1f }
        val pTheme = cur.tp(8.2f, C_NAVY, bold = true)
        val cellW = (CONTENT_W - 24f) / 5f
        val cellH = 26f
        for (idx in themes.indices) {
            val row = idx / 5
            val col = idx % 5
            val x = MARGIN_X + col * (cellW + 6f)
            val top = cur.y + row * (cellH + 6f)
            cur.c.drawRoundRect(RectF(x, top, x + cellW, top + cellH), 5f, 5f, sp)
            fp.color = themes[idx].second
            cur.c.drawCircle(x + 12f, top + cellH / 2f, 5.5f, fp)
            cur.c.drawText(themes[idx].first, x + 22f, top + 16f, pTheme)
        }
        cur.y += 66f

        cur.calloutBox(
            C_EM_LIGHT, C_EM, C_EM_DARK,
            "20 Offline App Fonts & Always-On Screen",
            "Select from 20 bundled fonts (Mono Console, Clean Sans, Tech Display, Classic Serif, Bold Console, Arial, Roboto, Inter, Garamond, Ubuntu & more) applied across every panel, and toggle Always-On Screen to keep your display awake during active monitoring."
        )

        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 9 — 08 SOUND SYSTEM, NOTES & AUTO-BACKUP
    // =========================================================================
    private fun drawPage9SoundNotesBackup(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 9)
        cur.headerFooter("08 · SOUND SYSTEM, NOTES & BACKUP")
        cur.titleBlock("Audio, haptics & records", "Voice, Sound System, Notes & Auto-Backup")

        cur.table(
            headers = listOf("Feature", "Details"),
            rows = listOf(
                listOf("SOUND SYSTEM", "Independent switches for Sound Synthesizer, Gauge Chimes, Countdown Pings (10s–1s), and Jackpot Fanfare (20x+), backed by TEST SOUND & TEST SOUND SYSTEM."),
                listOf("Haptic Intensity Slider", "Adjust vibration strength & pulse duration from 10% to 100% with live preview."),
                listOf("Robotic Voice TTS", "Speaks armed chains, T-10s warnings, spoken countdown (10s–1s), fired targets, jackpots & holds. Pick voices, engines, presets (Classic Robot, Deep Bot, Alien…), announcement volume, pitch & speed."),
                listOf("History Notes & Search", "Tap Note on any entry to attach a custom note (up to 140 chars), search entries by note or multiplier, or swipe left/right to clear an entry."),
                listOf("Auto-Clear (>50) & JSON Backup", "Optional auto-clear past 50 entries. Auto-Backup saves signal_history_backup.json every 30s and on changes/pause, with Restore & Save JSON."),
                listOf("Export Signal History", "Saves a readable .txt file via Android's system file picker including all attached custom notes alongside timestamps and multipliers.")
            ),
            weights = listOf(1.65f, 4.35f),
            pillCol = 0,
            pillColors = listOf(C_EM, C_AMBER, C_BLUE, C_EM_DARK, C_NAVY, C_BLUE_DARK),
            fontSize = 8.4f
        )

        cur.calloutBox(
            C_EM_LIGHT, C_EM, C_EM_DARK,
            "Permissions & 21 Offline Languages",
            "On first launch Android asks for location and notification permissions once; file imports/exports use Android's document picker without storage permissions. All 21 interface languages switch the whole UI offline (with RTL layout for Arabic): English, Setswana, Afrikaans, isiZulu, isiXhosa, Kiswahili, French, Spanish, Portuguese, German, Italian, Dutch, Hindi, Arabic, Chinese, Japanese, Korean, Russian, Turkish, Yoruba & Hausa."
        )

        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 10 — 09 UNDER THE HOOD & RESPONSIBLE PLAY
    // =========================================================================
    private fun drawPage10UnderHood(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 10)
        cur.headerFooter("09 · UNDER THE HOOD & RESPONSIBLE PLAY")
        cur.titleBlock("The engine, explained", "How signals are generated & good habits")

        // 4-step pipeline flow boxes
        val steps = listOf(
            "Crash time\n+ multiplier" to C_BLUE,
            "FNV-1a seed\nhash" to C_PUR,
            "Local PRNG\nsequence" to C_AMBER,
            "6 timed\nsignals" to C_EM
        )
        val boxW = (CONTENT_W - 42f) / 4f
        val fp = Paint(Paint.ANTI_ALIAS_FLAG)
        val pStep = cur.tp(8.8f, Color.WHITE, bold = true)
        val pArrow = cur.tp(11f, C_MUTE, bold = true).apply { textAlign = Paint.Align.CENTER }
        var fx = MARGIN_X
        val fy = cur.y
        for (i in steps.indices) {
            fp.color = steps[i].second
            cur.c.drawRoundRect(RectF(fx, fy, fx + boxW, fy + 44f), 7f, 7f, fp)
            val sl = StaticLayout.Builder.obtain(steps[i].first, 0, steps[i].first.length, pStep, (boxW - 8f).toInt())
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            cur.c.save()
            cur.c.translate(fx + 4f, fy + (44f - sl.height) / 2f)
            sl.draw(cur.c)
            cur.c.restore()
            if (i < steps.lastIndex) {
                cur.c.drawText("▶", fx + boxW + 7f, fy + 26f, pArrow)
            }
            fx += boxW + 14f
        }
        cur.y += 58f

        cur.bullets(
            listOf(
                "Seeded multipliers" to "Your crash time + multiplier always produce the same multipliers; the seconds of each time are random every run.",
                "ABKRNGV1 & ABKRNGV2 timing" to "In Settings, ABKRNGV1 uses +2/+4/+5/+7/+9/+10m offsets (1–6 signals) with seeded multipliers; ABKRNGV2 (High Spike Reset, 6x+) uses [2, 3, 5, 7, 9, 10] into +2/+3/+5/+7/+9/+10m sixty-second time windows with no multiplier (Page 11).",
                "Zero external game feed" to "No Aviator round outcomes are fetched from any server."
            ),
            size = 9.1f
        )

        cur.calloutBox(
            C_RED_LIGHT, C_RED, C_RED_DARK,
            "Why patterns never predict future rounds",
            "Each real Aviator round is cryptographically independent. A pink streak, a low run, a 4x recovery or a Blue Train minute does not increase the probability of the next round."
        )

        cur.sectionHeading("✓", C_EM, "Good-habit checklist")
        cur.twoBoxes(
            QuadColorText(
                C_EM_LIGHT, C_EM, C_EM_DARK,
                "Before & during play",
                "• Set strict budget & session time limits.\n• Never raise stakes to chase losses.\n• Take a break every 30–45 minutes."
            ),
            QuadColorText(
                C_BLUE_LIGHT, C_BLUE, C_BLUE_DARK,
                "Protect your wellbeing",
                "• Never stake bill, rent or family money.\n• Never borrow to play.\n• Stop at once if it stops being fun (begambleaware.org)."
            )
        )

        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 11 — 10 ENGINES & SECURITY (UPDATED ENGINE 02 FORMULA!)
    // =========================================================================
    private fun drawPage11EnginesAndSecurity(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 11)
        cur.headerFooter("10 · ABK RNGV12 ENGINE & SECURITY")
        cur.titleBlock("ABK_RNGV12", "ABKRNGV1 & ABKRNGV2 calculation engine · 1–6 signals")
        cur.paragraph("Switch ABK_RNGV12 in Settings between ABKRNGV1 (Auto: +2, +4, +5, +7, +9, +10m, 1–6 signals) and ABKRNGV2 (Manual · High Spike Reset Method: requires 6.00x+, offsets [2, 3, 5, 7, 9, 10] -> cumulative +2, +3, +5, +7, +9, +10m outputting 60s time windows with no multiplier).")
        cur.sectionHeading("1", C_BLUE, "ABKRNGV1 vs ABKRNGV2 intervals & animation")
        cur.table(
            headers = listOf("Mode / Input", "Step Rule", "Signal Offsets / Scan"),
            rows = listOf(
                listOf("ABKRNGV1 (Auto)", "1.00x–999,999.99x · 1–6 signals", "+2, +4, +5, +7, +9, +10m (multipliers seeded)"),
                listOf("ABKRNGV2 Sig 1–3", "High Spike Reset (6.00x+)", "+2, +3, +5m from pink time (60s windows)"),
                listOf("ABKRNGV2 Sig 4–6", "High Spike Reset (6.00x+)", "+7, +9, +10m from pink time (60s windows)"),
                listOf("Animation", "<20x: 3.5s · 20–49.99x: 7s", ">=50x: 12s · GET PREDICTION: 1.9s")
            ),
            weights = listOf(1.1f, 1.7f, 3.2f),
            pillCol = 0,
            pillColors = listOf(C_BLUE, C_EM, C_AMBER, C_PUR, C_NAVY, C_RED),
            fontSize = 7.9f
        )
        cur.sectionHeading("2", C_PUR, "Deterministic seed, PRNG & shared seconds")
        cur.bullets(listOf(
            "Seed text (ABKRNGV1)" to "HH:MM:SS|multiplier|RNGV12, using the recorded crash time and entered multiplier.",
            "Hash" to "FNV-1a 32-bit hash (offset basis 2166136261; prime 16777619).",
            "PRNG" to "32-bit linear congruential generator: state = (state × 1664525 + 1013904223) mod 2^32; output = state / 2^32.",
            "Shared Seconds" to "Both engines accept HH:MM:SS (or HH:MM as :00), floor (base + offset) to the minute, and add one unbiased random second 00–59.",
            "Input Isolation" to "Crash seconds never affect the generated signal minute or second; times >2m in the future count as yesterday."
        ), size = 8.4f)
        cur.sectionHeading("3", C_EM, "Multiplier paths (exclusive upper bounds, 2 decimals)")
        cur.table(
            headers = listOf("Path", "Condition", "Generated Range"),
            rows = listOf(
                listOf("Purple", "Crash multiplier >=5.00 and <10.00", "2.00x–9.00x"),
                listOf("Boost A", "ABS(M - 10/14/16) < 0.4; interval in 5,7,9,10m", "30x–70x"),
                listOf("Boost B", "ABS(M - 11/17/23) < 0.4; interval in 7,9,10m", "78x–151x"),
                listOf("Standard", "No Purple / Boost A / Boost B match", "10x–20x")
            ),
            weights = listOf(0.9f, 3.3f, 1.1f),
            pillCol = 0,
            pillColors = listOf(C_PUR, C_EM, C_BLUE, C_NAVY),
            fontSize = 8.0f
        )
        cur.calloutBox(C_AMBER_LIGHT, C_AMBER, C_AMBER_DARK,
            "Important interpretation",
            "The engine is deterministic software, not access to Aviator's internal RNG or future game outcomes. Its generated multipliers and times are calculated display targets, not guaranteed crash results or a prediction of the game's server.")
        cur.sectionHeading("4", C_PUR, "SHA-256 Fingerprint & Android Keystore HMAC")
        cur.paragraph("The fingerprint identifies the active ABK_RNGV12 engine, inputs and resulting schedule. Settings → Security also computes an HMAC-SHA-256 signature through the Android Keystore where supported.")
        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 12 — SUPPORTING MULTIPLIER ANALYSIS REFERENCE
    // =========================================================================
    private fun drawPage12StsV2Analysis(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 12)
        cur.headerFooter("11 · SUPPORTING MULTIPLIER ANALYSIS")
        cur.titleBlock("ABK analysis and data utilities", "Understanding the analysis tools")
        cur.paragraph("These functions summarize supplied inputs, generated schedules or recorded sample data. They are descriptive calculation tools, not forecasts of the next Aviator round.", size = 9.2f)

        cur.sectionHeading("1", C_BLUE, "Multiplier pattern features")
        cur.paragraph("For an entered multiplier, the supporting analysis utilities report whole-number and decimal digits, whole-number digit sum, adjacent repeated digits, whole-number palindrome, matching first/last digits, and distance to the nearest configured anchor (default: 10, 14, 16, 11, 17, 23).", size = 8.6f)

        cur.sectionHeading("2", C_AMBER, "Descriptive statistics")
        cur.paragraph("For recorded multiplier values: sample size, mean, median, minimum, maximum, population standard deviation, and the implemented 25th/75th percentile positions. Default minimum sample is 30. A smaller sample is INSUFFICIENT_SAMPLE; an available sample is descriptive only, not predictive.", size = 8.6f)

        cur.sectionHeading("3", C_PUR, "Time confluence")
        cur.paragraph("Supplied target timestamps are clustered within the default 10-second tolerance. The result reports cluster members, spread and agreement fraction. At least two-thirds agreement is CALCULATION_CLUSTER; otherwise DISAGREEMENT. This measures agreement between calculation paths only.", size = 8.6f)

        cur.sectionHeading("4", C_EM, "Calculation Quality Index (CQI)")
        cur.table(
            headers = listOf("Component", "Weight"),
            rows = listOf(
                listOf("Input validity", "25"),
                listOf("Timestamp freshness", "20"),
                listOf("Engine agreement", "20"),
                listOf("Data completeness", "20"),
                listOf("Schedule integrity", "15")
            ),
            weights = listOf(4.5f, 1.5f),
            fontSize = 8.1f
        )
        cur.paragraph("Missing components are omitted and remaining weights renormalized. HIGH = 80–100; MODERATE = 55–79; LOW = below 55. CQI is a calculation/data-quality score, not a probability of winning or of any multiplier.", size = 8.3f)

        cur.sectionHeading("5", C_RED, "Target status")
        cur.bullets(
            listOf(
                "PENDING" to "Current time is before the target timestamp.",
                "FIRED" to "Target time has arrived and is within the default 10-second late window.",
                "MISSED" to "Target time is more than the late-window threshold in the past."
            ),
            size = 8.5f
        )
        cur.calloutBox(
            C_RED_LIGHT, C_RED, C_RED_DARK,
            "Important limitation",
            "A pattern label, high CQI, matching time cluster, deterministic seed or FIRED status does not mean a game outcome is due or more likely. Aviator outcomes are generated independently. Never use these outputs to increase stakes, chase losses or treat a signal as guaranteed."
        )
        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 13 — TROUBLESHOOTING & QUICK CUT-OUT CARD
    // =========================================================================
    private fun drawPage13TroubleshootingQuickCard(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 13)
        cur.headerFooter("12 · TROUBLESHOOTING & QUICK REFERENCE")
        cur.titleBlock("When something looks wrong", "Troubleshooting & Quick Reference Card")

        cur.table(
            headers = listOf("Problem", "Try this"),
            rows = listOf(
                listOf("ENTER TIME / EXPIRED", "Fill Input 1 (HH:MM:SS) with a recent crash whose first signal hasn't already passed."),
                listOf("Stuck on STOP / HOLD", "Enter a new crash time and multiplier and tap GENERATE SIGNAL to clear Recovery Hold."),
                listOf("No sound or voice", "Enable Sound System toggles (Chimes/Pings/Fanfare) or Robotic Voice + check media volume."),
                listOf("Screen-lock turns off", "Set an Android PIN, pattern or biometric first in system settings, then re-enable."),
                listOf("Restore cleared history", "Open Settings -> Signal History Management and tap RESTORE JSON from local auto-backup.")
            ),
            weights = listOf(1.8f, 4.2f),
            fontSize = 8.3f
        )

        // Cut-Out Quick Card
        val cardTop = cur.y + 4f
        val fp = Paint(Paint.ANTI_ALIAS_FLAG)
        val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = C_NAVY; strokeWidth = 1.6f }
        val cardH = 344f
        val cardRect = RectF(MARGIN_X, cardTop, MARGIN_X + CONTENT_W, cardTop + cardH)
        fp.color = Color.WHITE
        cur.c.drawRoundRect(cardRect, 8f, 8f, fp)

        // Card header
        fp.color = C_NAVY
        cur.c.drawRoundRect(RectF(MARGIN_X, cardTop, MARGIN_X + CONTENT_W, cardTop + 26f), 8f, 8f, fp)
        cur.c.drawRect(MARGIN_X, cardTop + 14f, MARGIN_X + CONTENT_W, cardTop + 26f, fp)
        cur.c.drawText(
            "QUICK REFERENCE · CUT-OUT CARD",
            MARGIN_X + 12f,
            cardTop + 17f,
            cur.tp(9f, C_EM_BRIGHT, bold = true).apply { letterSpacing = 0.12f }
        )

        val cells = listOf(
            "ABK RNGV12 modes" to "ABKRNGV1 (Auto): +2,+4,+5,+7,+9,+10m | ABKRNGV2 (High Spike Reset, 6x+): +2,+3,+5,+7,+9,+10m (60s)",
            "Shared Seconds" to "Floor offset minute to :00 + unbiased random second 00–59",
            "Standard targets" to "<5.00x or >=10.00x non-boost -> 10x – 20x",
            "Purple path" to "5.00x to <10.00x -> 2.00x – 9.00x (excl. upper)",
            "Boost A" to "10 / 14 / 16x (<0.4) at 5,7,9,10m -> 30–70x",
            "Boost B" to "11 / 17 / 23x (<0.4) at 7,9,10m -> 78–151x",
            "Signal % & Anim" to "5%–99% · <20x 3.5s · 20–49.99x 7s · >=50x 12s",
            "Recovery hold" to "~4x · .xx · .01/.10 · mirror (Master ID: ABKRNMLV)",
            "Blue Train" to ":01 :03 :06 :08 (+10 min each series)",
            "T-10s & Audio" to "T-10s warning · Spoken 10s–1s · Pings · Fanfare",
            "Portrait PiP" to "Flicker-free 9:16 overlay + NEXT/PREVIOUS",
            "History & Backup" to "Notes · Search · Swipe clear · Auto-clear >50 · JSON backup"
        )
        val halfW = CONTENT_W / 2f
        val rowH = (cardH - 26f) / 6f
        val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_LINE; strokeWidth = 0.9f }
        val pt = cur.tp(8.4f, C_EM_DARK, bold = true)
        val pb = cur.tp(8.2f, C_INK)

        for (i in cells.indices) {
            val row = i / 2
            val col = i % 2
            val cx = MARGIN_X + col * halfW
            val cy = cardTop + 26f + row * rowH
            cur.c.drawText(cells[i].first, cx + 10f, cy + 16f, pt)
            val sl = cur.layout(cells[i].second, pb, halfW - 18f)
            cur.c.save()
            cur.c.translate(cx + 10f, cy + 21f)
            sl.draw(cur.c)
            cur.c.restore()
            if (col == 0) {
                cur.c.drawLine(MARGIN_X + halfW, cy, MARGIN_X + halfW, cy + rowH, lineP)
            }
            if (row < 5 && col == 0) {
                cur.c.drawLine(MARGIN_X, cy + rowH, MARGIN_X + CONTENT_W, cy + rowH, lineP)
            }
        }
        cur.c.drawRoundRect(cardRect, 8f, 8f, sp)

        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 14 — LAUNCH GAUGE & CLEAN INTERFACE
    // =========================================================================
    private fun drawPage14LaunchAndInterface(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 14)
        cur.headerFooter("13 · LAUNCH GAUGE & INTERFACE")
        cur.titleBlock("APP PRESENTATION", "Launch screen & clean interface")
        cur.paragraph("The system pre-splash cold launch displays the black-backed real Aviator app icon before handing off smoothly to the in-app launch screen, which uses the same orbital gauge structure as the Home screen: matching circular radar, rotating orbital tracks, sweep animation, centred multiplier, phase, Signal % and countdown positions. The launch percentage is only a loading-progress indicator; it is not a live prediction or a probability.")
        cur.sectionHeading("1", C_EM, "Real app icon pre-splash & consistent radar layout")
        cur.bullets(listOf(
            "Black-backed app icon launch" to "The Android launcher icon, app header badge and pre-splash window all display the black-backed real Aviator app icon inside the safe circular launch frame before opening the theme-tinted orbital gauge.",
            "Same geometry" to "The splash and Home gauges use the same responsive circular dimensions and concentric orbital layers.",
            "Responsive sizing" to "The gauge scales to the available screen width and reduces on short displays while remaining centred.",
            "Safe-area alignment" to "The launch overlay accounts for Android status and navigation insets so its centre does not drift or clip."
        ))
        cur.sectionHeading("2", C_BLUE, "Compact Settings and navigation")
        cur.bullets(listOf(
            "Settings controls" to "Settings shows concise control names, switches and the ABKRNGV1 / ABKRNGV2 engine chips without clutter. Detailed engine explanations stay in this Field Guide.",
            "Bottom navigation" to "The Home, Settings and Guide navigation capsule is centred with balanced icon and label spacing.",
            "Engine labels" to "ABK RNGV12 lets users toggle ABKRNGV1 or ABKRNGV2 mode directly in Settings."
        ))
        cur.calloutBox(C_AMBER_LIGHT, C_AMBER, C_AMBER_DARK, "If launch display looks misaligned", "Close and reopen the app. If the problem persists, update the app build and check Android display-size or font-size overrides. The app's launch progress does not confirm a live game connection or future result.")
        doc.finishPage(page)
    }


    // =========================================================================
    // PAGE 15 — APPLICATION-WIDE STRATEGY NOTES
    // =========================================================================
    private fun drawPage15AppWideNotes(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 15)
        cur.headerFooter("14 · APPLICATION-WIDE STRATEGY NOTES")
        cur.titleBlock("A · SHARED REFERENCES", "Application-wide strategy notes")
        cur.paragraph("ABK RNGV12 supports ABKRNGV1 (Auto: +2..+10m) and ABKRNGV2 (Manual · High Spike Reset: 6x+, +2..+10m sixty-second windows) modes. Both share one seconds rule and deterministic FNV-1a/LCG multiplier paths on Page 11.", size = 9.2f)
        cur.table(
            headers = listOf("Reference", "Values"),
            rows = listOf(
                listOf("ABKRNGV1 / ABKRNGV2", "ABKRNGV1: +2, +4, +5, +7, +9, +10m (multipliers). ABKRNGV2 (High Spike Reset, 6.00x+): +2, +3, +5, +7, +9, +10m (60s time windows only, SIGNAL 01–06)."),
                listOf("Power minutes", "3 and 8 - last or second-last digit of the minutes in the occurred crash time. Power minutes bring Jackpots and Recovery."),
                listOf("Jackpot minutes", "4, 7 and 9 - last or second-last digit of the minutes in the occurred crash time. A generated multiplier of 20x or higher is a jackpot signal."),
                listOf("Recovery numbers", "Same digits after the decimal point or on both sides: 3.44, 1.66, 2.00, 8.08, 9.09 and so forth. These result in the Blue Train.")
            ),
            weights = listOf(1.6f, 4.4f)
        )
        cur.sectionHeading("1", C_BLUE, "Shared seconds rule")
        cur.table(
            headers = listOf("Step", "Calculation", "Result"),
            rows = listOf(
                listOf("1 · Input time", "HH:MM:SS (or HH:MM as :00)", "Times >2m ahead count as yesterday"),
                listOf("2 · Minute cut", "(base + offsetMinutes * 60000) floored to :00", "Input seconds never change signal minute or second"),
                listOf("3 · Random second", "One unbiased random second 00–59 per signal", "windowSeconds = 60s in ABKRNGV2 (start - end)")
            ),
            weights = listOf(1.4f, 2.3f, 2.3f)
        )
        cur.bullets(listOf(
            "Rule" to "Every signal cuts the target minute down to :00 and picks one unbiased random second 00–59 via crypto.getRandomValues (fallback Math.random).",
            "Interpretation" to "Both engines calculate time windows and numbers only; neither predicts or guarantees any Aviator result."
        ))
        cur.calloutBox(C_EM_LIGHT, C_EM, C_EM_DARK, "Example · 16:05:30 (ABKRNGV1 vs ABKRNGV2)", "ABKRNGV1 (14.00x): +2, +4, +5, +7, +9, +10m (16:07..16:15, Boost A 30–70x on +5..+10). ABKRNGV2 (High Spike Reset, >=6x): 6 x 60s windows at 16:07, 16:08, 16:10, 16:12, 16:14, 16:15 (each with raw seconds :00).")
        cur.sectionHeading("2", C_PUR, "How this guide is organised")
        cur.bullets(listOf(
            "A · Application-wide notes" to "This page: Power, Jackpot, Recovery, shared seconds rule and ABKRNGV1/ABKRNGV2 interval rules.",
            "B · Engine-specific calculations" to "Pages 10-11: input processing, ABKRNGV1 vs ABKRNGV2 interval formulas, multiplier calculation, 60s windows, sequence and validation.",
            "C · Application features" to "Radar, Blue Train, countdown, history, Settings and Picture-in-Picture."
        ))
        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 16 — ABK LAST PATTERNS STRATEGY
    // =========================================================================
    private fun drawPage16LastPatterns(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 16)
        cur.headerFooter("15 · LAST PATTERNS STRATEGY")
        cur.titleBlock("C · HISTORY WATCH MODULE", "ABK Last Patterns Strategy (v1.0.1)")
        cur.paragraph("Reads the recent round history (last 40 rounds, oldest to newest), groups consecutive rounds of the same colour and looks for one specific sequence. It is a history watch and never changes the ABK RNGV12 prediction calculations. Historical patterns are observations, not reliable predictions of future crash outcomes.", size = 9.0f)
        cur.table(
            headers = listOf("Colour", "Multiplier"),
            rows = listOf(
                listOf("BLUE", "1.00x - 1.99x"),
                listOf("PURPLE", "2.00x - 9.99x"),
                listOf("PINK", "10.00x and above (breaks any Blue run)")
            ),
            weights = listOf(1.5f, 4.5f),
            pillCol = 0,
            pillColors = listOf(C_BLUE, C_PUR, C_RED)
        )
        cur.sectionHeading("1", C_BLUE, "Target sequence")
        cur.table(
            headers = listOf("Step", "Group", "Count rule"),
            rows = listOf(
                listOf("1", "BLUE", "exactly 2"),
                listOf("2", "PURPLE", "exactly 1"),
                listOf("3", "BLUE", "exactly 3"),
                listOf("4", "PURPLE", "exactly 2"),
                listOf("5", "BLUE", "3 or more")
            ),
            weights = listOf(1.0f, 2.0f, 3.0f)
        )
        cur.calloutBox(C_EM_LIGHT, C_EM, C_EM_DARK, "Follow-up: 4 consecutive Blue", "The four follow-up Blue results continue the same Blue run as step 5, so the final run must reach 7 Blue (3 + 4).")
        cur.sectionHeading("2", C_AMBER, "Status levels")
        cur.table(
            headers = listOf("Status", "Code", "When it appears"),
            rows = listOf(
                listOf("HIGH_CAUTION", "ABK_PATTERN_04", "Sequence found and its final Blue run has reached 7."),
                listOf("PATTERN_WATCH", "ABK_PATTERN_01", "Sequence found. Keep monitoring."),
                listOf("BLUE_STREAK_WATCH", "ABK_BLUE_04", "No sequence, current Blue streak of 4 or more."),
                listOf("NORMAL", "ABK_NORMAL", "No warning pattern in the history.")
            ),
            weights = listOf(2.0f, 1.8f, 3.4f),
            pillCol = 0,
            pillColors = listOf(C_RED, C_AMBER, C_BLUE, C_EM),
            fontSize = 8.0f
        )
        cur.calloutBox(C_AMBER_LIGHT, C_AMBER, C_AMBER_DARK, "Worked example", "1.45 1.82 | 2.45 | 1.32 1.76 1.91 | 2.15 3.40 | 1.21 1.55 1.88 1.40 1.62 1.73 1.95 -> groups 2 Blue, 1 Purple, 3 Blue, 2 Purple, 7 Blue -> HIGH_CAUTION (ABK_PATTERN_04).")
        cur.calloutBox(C_RED_LIGHT, C_RED, C_RED_DARK, "Remember", "A warning means look closely, not this will happen. Invalid values are ignored. Module file: ABK_LAST_PATTERNS_STRATEGY.js (docs/last-patterns).")
        doc.finishPage(page)
    }

    // =========================================================================
    // PAGE 17 — AUTOMATIC TIME-ZONE CLOCK
    // =========================================================================
    private fun drawPage17AutomaticTimeZone(doc: PdfDocument) {
        val (page, cur) = startPage(doc, 17)
        cur.headerFooter("16 · AUTOMATIC TIME-ZONE CLOCK")
        cur.titleBlock("C · LIVE CLOCK DISPLAY", "Automatic Time-Zone Detection")
        cur.paragraph("The LIVE CLOCK now places a time-zone label on its right side. For example, a device configured for Botswana displays GMT+2 GABORONE. The label is detected from the device's IANA time-zone setting; it is not permanently fixed to Gaborone.", size = 9.0f)
        cur.sectionHeading("1", C_BLUE, "How detection works")
        cur.bullets(listOf(
            "Time-zone identity" to "Reads the device's configured IANA time-zone identifier, such as Africa/Gaborone.",
            "GMT offset" to "Displays the current offset, such as GMT+2, using the date-aware time-zone rules.",
            "Automatic refresh" to "Refreshes with the live clock and reflects offset changes, including daylight-saving transitions where applicable.",
            "Local date and time" to "The date above the clock and the clock time continue to use the device's local settings."
        ))
        cur.calloutBox(C_EM_LIGHT, C_EM, C_EM_DARK, "Example", "GMT+2 GABORONE · If the device time zone is changed, the label updates automatically on the next clock tick.")
        cur.calloutBox(C_AMBER_LIGHT, C_AMBER, C_AMBER_DARK, "Device setting", "Automatic detection follows the device time-zone setting. Set the correct time zone in Android settings for an accurate location label and offset.")
        doc.finishPage(page)
    }

}
