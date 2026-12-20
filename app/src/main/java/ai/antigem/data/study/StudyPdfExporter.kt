package ai.antigem.data.study

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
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
 * True native Android PDF generator using android.graphics.pdf.PdfDocument (zero extra dependencies).
 * Exports Predicted Question Papers, Answer Keys, and Student Report Cards to Downloads/StudyGem_Archive/
 * plus Parent / Accountability Share Export via Intent.ACTION_SEND.
 */
object StudyPdfExporter {
    private const val PAGE_W = 595 // A4 points
    private const val PAGE_H = 842
    private const val MARGIN = 40f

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
        return writePdf(context, "StudyGem_${paper.exam}_${tag}_$stamp.pdf", lines)
    }

    fun exportReportCard(context: Context, card: StudentReportCard): Result<ExportedPdf> {
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val lines = mutableListOf(
            "# StudyGem Student Report Card",
            "Generated: $dateStr",
            "",
            "## Overall Performance Summary",
            "- Overall Grade: ${card.overallGrade} (${card.estimatedPercentileBand})",
            "- Overall Accuracy: ${card.overallAccuracy}%",
            "- Exam Integrity Trust Score: ${card.integrityScore}/100",
            "- Active Study Time Today: ${StudyActivityTracker.formatDuration(card.studyMinutesToday * 60L)}",
            "- Current Focus Streak: ${card.currentStreakDays} day(s)",
            "",
            "## Subject Breakdown (Accuracy vs Speed Quadrant)"
        )
        card.subjects.forEach { s ->
            lines += "- ${s.subject}: Grade ${s.grade} | Accuracy ${s.accuracyPercent}% | Avg ${s.avgSecondsPerQ}s/Q | ${s.quadrant} | Syllabus ${s.chaptersMastered}/${s.chaptersTotal}"
            if (s.weakTopics.isNotEmpty()) lines += "    Weak topics: ${s.weakTopics.joinToString(", ")}"
        }
        if (card.weakTopicHeatmap.isNotEmpty()) {
            lines += ""
            lines += "## Weak-Topic Priority Heatmap"
            card.weakTopicHeatmap.forEach { (topic, sev) -> lines += "- $topic (Priority: $sev/100)" }
        }
        val activity = StudyActivityTracker.today.value
        lines += ""
        lines += "## Today's Background Study Calculator (${activity.dateKey})"
        StudyActivityKind.entries.forEach { k ->
            val sec = activity.secondsByActivity[k] ?: 0L
            if (sec > 0) lines += "- ${k.label}: ${StudyActivityTracker.formatDuration(sec)}"
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        return writePdf(context, "StudyGem_ReportCard_$stamp.pdf", lines)
    }

    /** Shares an exported PDF or plain-text accountability report via Android Share Sheet. */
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

    private fun writePdf(context: Context, fileName: String, rawLines: List<String>): Result<ExportedPdf> = runCatching {
        val doc = PdfDocument()
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C25A3C")
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2937")
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = 10f
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.GRAY
            textSize = 8f
        }

        val maxWidth = PAGE_W - MARGIN * 2
        var pageNum = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create())
        var y = MARGIN + 8f

        fun newPage() {
            page.canvas.drawText("StudyGem • Page $pageNum", MARGIN, PAGE_H - 20f, footerPaint)
            doc.finishPage(page)
            pageNum++
            page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create())
            y = MARGIN + 8f
        }

        fun drawWrapped(text: String, paint: Paint, lineH: Float) {
            if (text.isEmpty()) {
                y += lineH * 0.55f
                return
            }
            val words = text.split(" ")
            val buf = StringBuilder()
            for (w in words) {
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
                line.startsWith("# ") -> { drawWrapped(line.removePrefix("# "), titlePaint, 20f); y += 4f }
                line.startsWith("## ") -> { y += 4f; drawWrapped(line.removePrefix("## "), headingPaint, 16f) }
                else -> drawWrapped(line, bodyPaint, 14f)
            }
        }
        page.canvas.drawText("StudyGem • Page $pageNum", MARGIN, PAGE_H - 20f, footerPaint)
        doc.finishPage(page)

        // Save directly to Downloads/StudyGem_Archive/ (with MediaStore fallback)
        val directFile = runCatching {
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val dir = File(downloads, "StudyGem_Archive").apply { mkdirs() }
            val out = File(dir, fileName)
            out.outputStream().use { doc.writeTo(it) }
            out
        }.getOrNull()

        if (directFile != null && directFile.exists()) {
            doc.close()
            val uri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", directFile)
            }.getOrNull()
            return@runCatching ExportedPdf("Downloads/StudyGem_Archive/$fileName", uri)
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
            return@runCatching ExportedPdf("Downloads/StudyGem_Archive/$fileName", uri)
        }

        val fallbackDir = File(context.filesDir, "StudyGem_Archive").apply { mkdirs() }
        val fallback = File(fallbackDir, fileName)
        fallback.outputStream().use { doc.writeTo(it) }
        doc.close()
        val uri = runCatching { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", fallback) }.getOrNull()
        ExportedPdf(fallback.absolutePath, uri)
    }
}
