package ai.antigem.ui.study

import ai.antigem.data.notes.NotesRepository
import ai.antigem.data.study.StudyRepository
import ai.antigem.theme.ClaudeTerracotta
import ai.antigem.ui.components.MarkdownContent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Built-in Study Reader combining Android's native PdfRenderer (zoom, page jump, night invert,
 * bookmarks & last-read page resume) with a live Markdown + LaTeX / mhchem notes reader.
 */
@Composable
fun StudyReaderTab(
    onAskTutorAbout: (String) -> Unit,
    onSendOcrToTutor: ((imagePath: String, prompt: String) -> Unit)? = null
) {
    val context = LocalContext.current
    val ocrScope = rememberCoroutineScope()
    var mode by remember { mutableIntStateOf(0) } // 0 = PDF, 1 = Markdown / LaTeX
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var isProcessingOcr by remember { mutableStateOf(false) }

    val ocrPrompt = "Transcribe this handwritten/textbook study notes image into clean, structured Markdown with proper LaTeX (\u0024...\u0024 / \u0024\u0024...\u0024\u0024) and chemistry notation (\\ce{...}). Preserve headings, formulas, diagrams (described briefly), and mark any unclear word as [unclear]. After transcribing, I will tap Save to Notes."

    // Bug #3 FIXED: Downscale/compress OCR images on Dispatchers.IO instead of blocking main thread
    fun compressAndForwardOcr(srcUri: Uri?, srcFile: File?) {
        val callback = onSendOcrToTutor ?: return
        isProcessingOcr = true
        ocrScope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(context.filesDir, "study/ocr").apply { mkdirs() }
                    val rawBmp: Bitmap? = when {
                        srcUri != null -> context.contentResolver.openInputStream(srcUri)?.use { BitmapFactory.decodeStream(it) }
                        srcFile != null && srcFile.exists() -> BitmapFactory.decodeFile(srcFile.absolutePath)
                        else -> null
                    }
                    val dest = File(dir, "ocr_${System.currentTimeMillis()}.jpg")
                    if (rawBmp != null) {
                        val maxSide = 1600
                        val scale = minOf(1f, maxSide.toFloat() / maxOf(rawBmp.width, rawBmp.height).coerceAtLeast(1))
                        val finalBmp = if (scale < 0.99f) {
                            Bitmap.createScaledBitmap(rawBmp, (rawBmp.width * scale).toInt(), (rawBmp.height * scale).toInt(), true)
                        } else rawBmp
                        dest.outputStream().use { out -> finalBmp.compress(Bitmap.CompressFormat.JPEG, 82, out) }
                        if (finalBmp !== rawBmp) rawBmp.recycle()
                        finalBmp.recycle()
                        if (srcFile != null && srcFile != dest) srcFile.delete()
                        dest.absolutePath
                    } else null
                }.getOrNull()
            }
            isProcessingOcr = false
            if (!savedPath.isNullOrBlank()) callback(savedPath, ocrPrompt)
        }
    }

    val galleryOcrPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        ai.antigem.data.study.ExamProctorMonitor.suspendForSystemPicker(false)
        if (uri != null) compressAndForwardOcr(uri, null)
    }

    val cameraOcrLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        ai.antigem.data.study.ExamProctorMonitor.suspendForSystemPicker(false)
        val file = pendingCameraFile
        if (saved && file != null && file.exists()) compressAndForwardOcr(null, file)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = mode == 0,
                onClick = { mode = 0 },
                label = { Text("PDF Reader") },
                leadingIcon = { Icon(Icons.Outlined.PictureAsPdf, null, Modifier.size(16.dp)) }
            )
            FilterChip(
                selected = mode == 1,
                onClick = { mode = 1 },
                label = { Text("Markdown & LaTeX") },
                leadingIcon = { Icon(Icons.Outlined.Functions, null, Modifier.size(16.dp)) }
            )
            if (onSendOcrToTutor != null) {
                AssistChip(
                    enabled = !isProcessingOcr,
                    onClick = {
                        runCatching {
                            val dir = File(context.filesDir, "study/ocr").apply { mkdirs() }
                            val file = File(dir, "ocr_cam_${System.currentTimeMillis()}.jpg")
                            pendingCameraFile = file
                            ai.antigem.data.study.ExamProctorMonitor.suspendForSystemPicker(true)
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                            cameraOcrLauncher.launch(uri)
                        }.onFailure {
                            ai.antigem.data.study.ExamProctorMonitor.suspendForSystemPicker(true)
                            galleryOcrPicker.launch("image/*")
                        }
                    },
                    label = { Text(if (isProcessingOcr) "Compressing..." else "Snap OCR") },
                    leadingIcon = { Icon(Icons.Outlined.CameraAlt, null, Modifier.size(16.dp)) }
                )
                AssistChip(
                    enabled = !isProcessingOcr,
                    onClick = {
                        ai.antigem.data.study.ExamProctorMonitor.suspendForSystemPicker(true)
                        galleryOcrPicker.launch("image/*")
                    },
                    label = { Text("OCR Image") },
                    leadingIcon = { Icon(Icons.Outlined.DocumentScanner, null, Modifier.size(16.dp)) }
                )
            }
        }
        if (mode == 0) PdfReaderSection(onAskTutorAbout) else MarkdownLatexSection(onAskTutorAbout)
    }
}

@Composable
private fun PdfReaderSection(onAskTutorAbout: (String) -> Unit) {
    val context = LocalContext.current
    val studyData by StudyRepository.data.collectAsState()

    var activeUri by remember { mutableStateOf<String?>(null) }
    var docTitle by remember { mutableStateOf("") }
    var pageIndex by remember { mutableIntStateOf(0) }
    var pageCount by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var nightInvert by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var pageBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var showJumpDialog by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val key = uri.toString()
            activeUri = key
            docTitle = uri.lastPathSegment?.substringAfterLast('/') ?: "Study PDF"
            pageIndex = studyData.lastReadPages[key] ?: 0
            errorMsg = null
        }
    }

    // Render current page safely on IO dispatcher
    LaunchedEffect(activeUri, pageIndex, zoom) {
        val key = activeUri ?: return@LaunchedEffect
        val rendered = withContext(Dispatchers.IO) {
            runCatching {
                val pfd: ParcelFileDescriptor? = if (key.startsWith("content://")) {
                    context.contentResolver.openFileDescriptor(Uri.parse(key), "r")
                } else {
                    val f = File(key)
                    if (f.exists()) ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY) else null
                }
                requireNotNull(pfd) { "Cannot open PDF file." }
                pfd.use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        val count = renderer.pageCount
                        val safeIdx = pageIndex.coerceIn(0, (count - 1).coerceAtLeast(0))
                        renderer.openPage(safeIdx).use { page ->
                            val scale = (2f * zoom.coerceIn(0.8f, 2.5f))
                            val w = (page.width * scale).toInt().coerceIn(300, 2600)
                            val h = (page.height * scale).toInt().coerceIn(300, 3600)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(android.graphics.Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            Triple(bmp, count, safeIdx)
                        }
                    }
                }
            }
        }
        rendered.onSuccess { (bmp, count, safeIdx) ->
            pageBitmap = bmp
            pageCount = count
            if (safeIdx != pageIndex) pageIndex = safeIdx
            errorMsg = null
            StudyRepository.saveLastReadPage(key, safeIdx)
        }.onFailure {
            errorMsg = it.message ?: "Failed to render PDF"
            pageBitmap = null
        }
    }

    val invertFilter = remember {
        ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        // Controls bar
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilledTonalButton(
                onClick = { picker.launch(arrayOf("application/pdf")) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Outlined.FolderOpen, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Open PDF", fontSize = 12.sp)
            }
            if (activeUri != null) {
                IconButton(onClick = { nightInvert = !nightInvert }) {
                    Icon(
                        if (nightInvert) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                        contentDescription = "Night invert",
                        tint = if (nightInvert) ClaudeTerracotta else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = {
                    val key = activeUri ?: return@IconButton
                    StudyRepository.addPdfBookmark(key, docTitle, pageIndex)
                }) {
                    Icon(Icons.Outlined.BookmarkAdd, contentDescription = "Bookmark page")
                }
            }
            IconButton(onClick = { showBookmarks = !showBookmarks }) {
                Icon(Icons.Outlined.Bookmarks, contentDescription = "Bookmarks")
            }
            Spacer(Modifier.weight(1f))
            if (activeUri != null) {
                IconButton(onClick = {
                    onAskTutorAbout("Explain the concepts on page ${pageIndex + 1} of my study PDF \"$docTitle\" and give me 3 practice questions.")
                }) {
                    Icon(Icons.Outlined.Psychology, contentDescription = "Ask Tutor", tint = ClaudeTerracotta)
                }
            }
        }

        if (showBookmarks && studyData.pdfBookmarks.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Bookmarks", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    studyData.pdfBookmarks.take(6).forEach { bm ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    activeUri = bm.uriOrPath
                                    docTitle = bm.title
                                    pageIndex = bm.page
                                    showBookmarks = false
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${bm.title} — p.${bm.page + 1}", fontSize = 12.sp, modifier = Modifier.weight(1f))
                            IconButton(
                                onClick = { StudyRepository.deletePdfBookmark(bm.id) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Outlined.Delete, null, Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        when {
            errorMsg != null -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(errorMsg.orEmpty(), color = MaterialTheme.colorScheme.error)
                }
            }
            pageBitmap == null -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.PictureAsPdf, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Open any study PDF (NCERT, notes, PYQs)", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Last page and bookmarks are saved automatically.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            else -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(if (nightInvert) Color.Black else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Image(
                        bitmap = pageBitmap!!.asImageBitmap(),
                        contentDescription = "PDF page ${pageIndex + 1}",
                        contentScale = ContentScale.Fit,
                        colorFilter = if (nightInvert) invertFilter else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(min = (340 * zoom).dp)
                            .padding(6.dp)
                    )
                }
                // Footer pager & zoom
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(enabled = pageIndex > 0, onClick = { pageIndex-- }) {
                        Icon(Icons.Outlined.ChevronLeft, contentDescription = "Previous page")
                    }
                    TextButton(onClick = { showJumpDialog = true }) {
                        Text("Page ${pageIndex + 1} / $pageCount", fontWeight = FontWeight.Medium)
                    }
                    IconButton(enabled = pageIndex < pageCount - 1, onClick = { pageIndex++ }) {
                        Icon(Icons.Outlined.ChevronRight, contentDescription = "Next page")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { zoom = (zoom - 0.25f).coerceAtLeast(0.8f) }) {
                            Icon(Icons.Outlined.ZoomOut, contentDescription = "Zoom out")
                        }
                        IconButton(onClick = { zoom = (zoom + 0.25f).coerceAtMost(2.5f) }) {
                            Icon(Icons.Outlined.ZoomIn, contentDescription = "Zoom in")
                        }
                    }
                }
            }
        }
    }

    if (showJumpDialog && pageCount > 0) {
        var input by remember { mutableStateOf("${pageIndex + 1}") }
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            title = { Text("Jump to page (1–$pageCount)") },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.filter(Char::isDigit) },
                    singleLine = true,
                    label = { Text("Page number") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    input.toIntOrNull()?.let { p ->
                        pageIndex = (p - 1).coerceIn(0, pageCount - 1)
                    }
                    showJumpDialog = false
                }) { Text("Go") }
            },
            dismissButton = { TextButton(onClick = { showJumpDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun MarkdownLatexSection(onAskTutorAbout: (String) -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { NotesRepository.init(context) }
    val notes by NotesRepository.notes.collectAsState()
    var previewMode by remember { mutableStateOf(true) }
    var text by remember {
        mutableStateOf(
            "# Quick Formula Sheet\n\n" +
                "Write **Markdown**, inline math like \u0024E = mc^2\u0024, display equations:\n\n" +
                "\u0024\u0024x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}\u0024\u0024\n\n" +
                "Or chemistry: \u0024\\ce{2H2 + O2 -> 2H2O}\u0024\n\n" +
                "Tap any saved note below to preview it with full LaTeX rendering."
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = previewMode, onClick = { previewMode = true }, label = { Text("Preview") })
                FilterChip(selected = !previewMode, onClick = { previewMode = false }, label = { Text("Edit") })
            }
            TextButton(onClick = {
                onAskTutorAbout("Explain and verify these study notes, and point out any missing formulas:\n\n$text")
            }) {
                Text("Check with Tutor")
            }
        }

        if (notes.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                notes.take(8).forEach { note ->
                    AssistChip(
                        onClick = {
                            text = buildString {
                                if (note.title.isNotBlank()) append("# ${note.title}\n\n")
                                append(note.text)
                            }
                            previewMode = true
                        },
                        label = { Text(note.title.ifBlank { "Untitled" }.take(20), fontSize = 12.sp) }
                    )
                }
            }
        }

        if (previewMode) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(modifier = Modifier.padding(14.dp)) {
                    MarkdownContent(content = text)
                }
            }
        } else {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp),
                label = { Text("Markdown / LaTeX source") }
            )
        }
    }
}
