package ai.antigem.data.study

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExportedPdf(
    val displayPath: String,
    val shareUri: Uri?
)

/**
 * True native Android PDF generator using android.graphics.pdf.PdfDocument.
 * - Exports styled Predicted Question Papers & Answer Keys to Downloads/StudyGem_Archive/
 * - Exports visually styled Student Report Cards (header banner, grade badge, subject bars)
 * - Safely wraps ultra-long spaceless formulas/URLs across lines
 * - Shares PDFs via Intent.ACTION_SEND
 */
object StudyPdfExporter {
    private const val PAGE_W = 595 // A4 points
    private const val PAGE_H = 842
    private const val MARGIN = 36f
    private val BRAND = Color.parseColor("#C25A3C")
    private val DARK = Color.parseColor("#111827")
    private val MUTED = Color.parseColor("#4B5563")
    private val LIGHT_BG = Color.parseColor("#F3F4F6")

    fun exportPredictedPaper(context: Context, paper: PredictedPaper, includeAnswerKey: Boolean): Result<ExportedPdf> {
        val lines = mutableListOf<String>()
        lines += "# ${paper.title}${if (includeAnswerKey) " — ANSWER KEY & SOLUTIONS" else ""}"
        lines += "Exam: ${paper.exam}   |   Duration: ${paper.durationMinutes} min   |   Max Marks: ${paper.totalMarks}"
        lines += ""
        if (!includeAnswerKey && paper.instructions.isNotEmpty()) {
            lines += "## General Instructions"
            paper.instructions.forEachIndexed { idx, s -> lines += "${idx + 1}. $s" }
            lines += ""
        }
        if (paper.weightage.isNotEmpty()) {
            lines += "## Smart Confidence & Weightage Table"
            paper.weightage.forEach { w ->
                lines += "- [${w.confidence.uppercase()}] ${w.subject} — ${w.topic} (~${w.predictedMarks}m): ${w.reason}"
            }
            lines += ""
        }
        lines += if (includeAnswerKey) "## Answer Key & Detailed Solutions" else "## Questions"
        paper.questions.forEachIndexed { idx, q ->
            lines += ""
            lines += "Q.${idx + 1} [${q.subject} • ${q.topic}] ${q.question}"
            if (!includeAnswerKey) {
                if (q.type == MockQuestionType.INTEGER) {
                    lines += "   Answer (Integer): ____________"
                } else {
                    q.options.forEachIndexed { oi, opt -> lines += "   (${'A' + oi}) $opt" }
                }
            } else {
                val ans = if (q.type == MockQuestionType.INTEGER) q.integerAnswer
                else "${'A' + q.correctIndex}. ${q.options.getOrElse(q.correctIndex) { "" }}"
                lines += "   CORRECT: $ans"
                if (q.explanation.isNotBlank()) lines += "   Solution: ${q.explanation}"
            }
        }
        val tag = if (includeAnswerKey) "AnswerKey" else "QuestionPaper"
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        return writeTextPdf(context, "StudyGem_${paper.exam}_${tag}_$stamp.pdf", paper.title, "${paper.exam} • ${paper.durationMinutes} min • ${paper.totalMarks} marks", lines)
    }

    fun exportReportCard(context: Context, card: StudentReportCard): Result<ExportedPdf> = runCatching {
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 1).create())
        val canvas = page.canvas

        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val text = Paint(Paint.ANTI_ALIAS_FLAG)

        // Header banner
        fill.color = BRAND
        canvas.drawRoundRect(RectF(MARGIN, 28f, PAGE_W - MARGIN, 108f), 14f, 14f, fill)
        text.color = Color.WHITE
        text.textSize = 20f
        text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("StudyGem Student Report Card", MARGIN + 18f, 62f, text)
        text.textSize = 11f
        text.typeface = Typeface.DEFAULT
        canvas.drawText("Generated: $dateStr   •   ${card.estimatedPercentileBand}", MARGIN + 18f, 86f, text)

        // KPI row
        var y = 128f
        val kpis = listOf(
            Triple("GRADE", card.overallGrade, BRAND),
            Triple("ACCURACY", "${card.overallAccuracy}%", Color.parseColor("#2563EB")),
            Triple("INTEGRITY", "${card.integrityScore}/100", Color.parseColor("#16A34A")),
            Triple("TODAY", StudyActivityTracker.formatDuration(card.studyMinutesToday * 60L), Color.parseColor("#9333EA"))
        )
        val cardW = (PAGE_W - MARGIN * 2 - 24f) / 4f
        kpis.forEachIndexed { idx, (label, value, color) ->
            val left = MARGIN + idx * (cardW + 8f)
            fill.color = LIGHT_BG
            canvas.drawRoundRect(RectF(left, y, left + cardW, y + 62f), 10f, 10f, fill)
            text.color = MUTED
            text.textSize = 9f
            text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(label, left + 10f, y + 20f, text)
            text.color = color
            text.textSize = 18f
            canvas.drawText(value, left + 10f, y + 46f, text)
        }

        // Subject Performance Bars
        y += 88f
        text.color = DARK
        text.textSize = 13f
        text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("Subject Performance & Accuracy/Speed Quadrant", MARGIN, y, text)
        y += 16f
        val maxBarW = PAGE_W - MARGIN * 2 - 140f
        card.subjects.forEach { s ->
            val barColor = subjectAccentColorInt(s.subject)
            fill.color = LIGHT_BG
            canvas.drawRoundRect(RectF(MARGIN, y, PAGE_W - MARGIN, y + 44f), 8f, 8f, fill)
            text.color = DARK
            text.textSize = 11f
            text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText("${s.subject}  (${s.grade})", MARGIN + 10f, y + 18f, text)
            text.color = MUTED
            text.textSize = 9f
            text.typeface = Typeface.DEFAULT
            canvas.drawText("${s.quadrant} • Syllabus ${s.chaptersMastered}/${s.chaptersTotal}", MARGIN + 10f, y + 34f, text)

            val barLeft = PAGE_W - MARGIN - maxBarW - 50f
            fill.color = Color.parseColor("#E5E7EB")
            canvas.drawRoundRect(RectF(barLeft, y + 18f, barLeft + maxBarW, y + 28f), 5f, 5f, fill)
            fill.color = barColor
            val fw = (maxBarW * (s.accuracyPercent / 100f)).coerceIn(4f, maxBarW)
            canvas.drawRoundRect(RectF(barLeft, y + 18f, barLeft + fw, y + 28f), 5f, 5f, fill)
            text.color = barColor
            text.textSize = 11f
            text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText("${s.accuracyPercent}%", barLeft + maxBarW + 8f, y + 27f, text)
            y += 52f
        }

        // Weak-Topic Heatmap
        if (card.weakTopicHeatmap.isNotEmpty() && y < PAGE_H - 170f) {
            y += 10f
            text.color = DARK
            text.textSize = 13f
            text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText("Weak-Topic Priority Heatmap", MARGIN, y, text)
            y += 14f
            card.weakTopicHeatmap.take(6).forEach { (topic, sev) ->
                val hc = if (sev >= 75) Color.parseColor("#DC2626") else if (sev >= 50) Color.parseColor("#EA580C") else Color.parseColor("#D97706")
                fill.color = Color.argb(30, Color.red(hc), Color.green(hc), Color.blue(hc))
                canvas.drawRoundRect(RectF(MARGIN, y, PAGE_W - MARGIN, y + 24f), 6f, 6f, fill)
                text.color = DARK
                text.textSize = 10f
                text.typeface = Typeface.DEFAULT
                canvas.drawText(topic.take(60), MARGIN + 10f, y + 16f, text)
                text.color = hc
                text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                canvas.drawText("Priority $sev/100", PAGE_W - MARGIN - 85f, y + 16f, text)
                y += 30f
            }
        }

        // Footer
        text.color = Color.GRAY
        text.textSize = 8f
        text.typeface = Typeface.DEFAULT
        canvas.drawText("StudyGem Report Card • Streak: ${card.currentStreakDays} day(s) • Page 1", MARGIN, PAGE_H - 20f, text)
        doc.finishPage(page)

        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        savePdfDocument(context, doc, "StudyGem_ReportCard_$stamp.pdf")
    }

    fun shareReport(context: Context, title: String, summaryText: String, pdfUri: Uri?) {
        StudyAuditLog.record("REPORT_SHARED", "Parent/Accountability share: $title")
        val intent = Intent(Intent.ACTION_SEND).apply {
            if (pdfUri != null) {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, pdfUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                type = "text/plain"
            }
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, summaryText)
        }
        context.startActivity(Intent.createChooser(intent, "Share StudyGem Report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun writeTextPdf(
        context: Context,
        fileName: String,
        bannerTitle: String,
        bannerSubtitle: String,
        rawLines: List<String>
    ): Result<ExportedPdf> = runCatching {
        val doc = PdfDocument()
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val bannerText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 15f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DARK; textSize = 11.5f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DARK; textSize = 9.8f }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY; textSize = 8f }

        val maxWidth = PAGE_W - MARGIN * 2
        var pageNum = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create())
        var y = 32f

        // Styled page-1 banner
        fill.color = BRAND
        page.canvas.drawRoundRect(RectF(MARGIN, 24f, PAGE_W - MARGIN, 76f), 10f, 10f, fill)
        page.canvas.drawText(bannerTitle.take(62), MARGIN + 14f, 47f, bannerText)
        bannerText.textSize = 9.5f
        bannerText.typeface = Typeface.DEFAULT
        page.canvas.drawText(bannerSubtitle.take(80), MARGIN + 14f, 64f, bannerText)
        y = 94f

        fun newPage() {
            page.canvas.drawText("StudyGem • Page $pageNum", MARGIN, PAGE_H - 20f, footerPaint)
            doc.finishPage(page)
            pageNum++
            page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create())
            y = MARGIN + 8f
        }

        // Bug #5 fixed: splits ultra-long spaceless words/formulas character-by-character so nothing clips
        fun breakLongToken(token: String, paint: Paint): List<String> {
            if (paint.measureText(token) <= maxWidth) return listOf(token)
            val chunks = mutableListOf<String>()
            val cur = StringBuilder()
            for (ch in token) {
                val next = cur.toString() + ch
                if (paint.measureText(next) > maxWidth && cur.isNotEmpty()) {
                    chunks += cur.toString()
                    cur.clear().append(ch)
                } else {
                    cur.append(ch)
                }
            }
            if (cur.isNotEmpty()) chunks += cur.toString()
            return chunks
        }

        fun drawWrapped(text: String, paint: Paint, lineH: Float) {
            if (text.isEmpty()) {
                y += lineH * 0.55f
                return
            }
            val tokens = text.split(" ").flatMap { breakLongToken(it, paint) }
            val buf = StringBuilder()
            for (w in tokens) {
                val candidate = if (buf.isEmpty()) w else "$buf $w"
                if (paint.measureText(candidate) > maxWidth && buf.isNotEmpty()) {
                    if (y + lineH > PAGE_H - 36f) newPage()
                    page.canvas.drawText(buf.toString(), MARGIN, y, paint)
                    y += lineH
                    buf.clear().append(w)
                } else {
                    buf.clear().append(candidate)
                }
            }
            if (buf.isNotEmpty()) {
                if (y + lineH > PAGE_H - 36f) newPage()
                page.canvas.drawText(buf.toString(), MARGIN, y, paint)
                y += lineH
            }
        }

        rawLines.forEach { line ->
            when {
                line.startsWith("# ") -> Unit // already shown in banner
                line.startsWith("## ") -> { y += 6f; drawWrapped(line.removePrefix("## "), headingPaint, 16f) }
                else -> drawWrapped(line, bodyPaint, 13.5f)
            }
        }
        page.canvas.drawText("StudyGem • Page $pageNum", MARGIN, PAGE_H - 20f, footerPaint)
        doc.finishPage(page)

        savePdfDocument(context, doc, fileName)
    }

    private fun savePdfDocument(context: Context, doc: PdfDocument, fileName: String): ExportedPdf {
        val directFile = runCatching {
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val dir = File(downloads, "StudyGem_Archive").apply { mkdirs() }
            val out = File(dir, fileName)
            out.outputStream().use { doc.writeTo(it) }
            out
        }.getOrNull()

        if (directFile != null && directFile.exists()) {
            doc.close()
            val uri = runCatching { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", directFile) }.getOrNull()
            return ExportedPdf("Downloads/StudyGem_Archive/$fileName", uri)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/StudyGem_Archive")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed creating PDF in Downloads")
            context.contentResolver.openOutputStream(uri)?.use { doc.writeTo(it) }
                ?: error("Failed writing PDF stream")
            doc.close()
            return ExportedPdf("Downloads/StudyGem_Archive/$fileName", uri)
        }

        val fallbackDir = File(context.filesDir, "StudyGem_Archive").apply { mkdirs() }
        val fallback = File(fallbackDir, fileName)
        fallback.outputStream().use { doc.writeTo(it) }
        doc.close()
        val uri = runCatching { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", fallback) }.getOrNull()
        return ExportedPdf(fallback.absolutePath, uri)
    }

    private fun subjectAccentColorInt(subject: String): Int = when {
        subject.contains("phys", true) -> Color.parseColor("#2979FF")
        subject.contains("chem", true) -> Color.parseColor("#00A854")
        subject.contains("math", true) -> Color.parseColor("#F59E0B")
        subject.contains("bio", true) -> Color.parseColor("#9333EA")
        else -> BRAND
    }
}
