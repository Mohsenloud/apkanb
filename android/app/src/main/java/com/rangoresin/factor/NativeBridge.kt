package com.rangoresin.factor

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

class NativeBridge(
    private val context: Context,
    private val onPrintRequested: () -> Unit,
    private val onDarkModeChanged: (Boolean) -> Unit,
    private val onOpenServerSettings: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun isAndroidApp(): Boolean = true

    @JavascriptInterface
    fun getAppVersion(): String = BuildConfig.VERSION_NAME

    @JavascriptInterface
    fun downloadBlobBase64(base64Data: String, fileName: String, mimeType: String?) {
        val bytes = decodeBase64Safely(base64Data) ?: run {
            showToast("ذخیره‌سازی فایل انجام نشد (حجم یا فرمت نامعتبر)")
            return
        }

        val safeName = sanitizeFileName(fileName)
        val safeMime = sanitizeMimeType(mimeType)

        val saved = try {
            saveToDownloads(bytes, safeName, safeMime)
        } catch (_: Exception) {
            false
        }

        if (saved) {
            showToast("فایل در پوشه Downloads ذخیره شد: $safeName")
        } else {
            showToast("خطا در ذخیره فایل در حافظه دستگاه")
        }
    }

    @JavascriptInterface
    fun shareFileBase64(base64Data: String, fileName: String, mimeType: String?) {
        val bytes = decodeBase64Safely(base64Data) ?: run {
            showToast("آماده‌سازی فایل برای اشتراک‌گذاری ناموفق بود")
            return
        }

        val safeName = sanitizeFileName(fileName)
        val safeMime = sanitizeMimeType(mimeType)

        try {
            val sharedDir = File(context.cacheDir, "shared_files")
            if (!sharedDir.exists()) {
                sharedDir.mkdirs()
            }
            cleanupOldSharedFiles(sharedDir)

            val outFile = File(sharedDir, safeName)
            FileOutputStream(outFile).use { it.write(bytes) }

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )

            mainHandler.post {
                try {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = safeMime
                        putExtra(Intent.EXTRA_STREAM, contentUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(shareIntent, "اشتراک‌گذاری فایل")
                    chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(chooser)
                } catch (_: Exception) {
                    Toast.makeText(context, "برنامه‌ای برای اشتراک‌گذاری یافت نشد", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (_: Exception) {
            showToast("خطا در اشتراک‌گذاری فایل")
        }
    }

    @JavascriptInterface
    fun printCurrentPage() {
        mainHandler.post { onPrintRequested() }
    }

    @JavascriptInterface
    fun setDarkMode(isDark: Boolean) {
        mainHandler.post { onDarkModeChanged(isDark) }
    }

    @JavascriptInterface
    fun openServerSettings() {
        mainHandler.post { onOpenServerSettings() }
    }

    private fun saveToDownloads(bytes: ByteArray, safeName: String, safeMime: String): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, safeMime)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            } catch (_: Exception) {
                resolver.delete(uri, null, null)
                false
            }
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!downloadsDir.exists()) downloadsDir.mkdirs()
            val targetFile = uniqueFile(downloadsDir, safeName)
            FileOutputStream(targetFile).use { it.write(bytes) }
            true
        }
    }

    private fun uniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dotIndex = fileName.lastIndexOf('.')
        val base = if (dotIndex > 0) fileName.substring(0, dotIndex) else fileName
        val ext = if (dotIndex > 0) fileName.substring(dotIndex) else ""
        var counter = 1
        while (candidate.exists() && counter < 1000) {
            candidate = File(dir, "${base}_$counter$ext")
            counter++
        }
        return candidate
    }

    private fun cleanupOldSharedFiles(dir: File) {
        val cutoff = System.currentTimeMillis() - SHARED_FILE_MAX_AGE_MS
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }

    private fun decodeBase64Safely(raw: String): ByteArray? {
        if (raw.isBlank()) return null
        val payload = if (raw.contains(",")) raw.substringAfter(",") else raw
        if (payload.length > MAX_BASE64_LENGTH) return null
        return try {
            val decoded = Base64.decode(payload, Base64.DEFAULT)
            if (decoded.size > MAX_FILE_BYTES) null else decoded
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun showToast(message: String) {
        mainHandler.post {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val MAX_FILE_BYTES = 25 * 1024 * 1024
        private const val MAX_BASE64_LENGTH = 35_000_000
        private const val SHARED_FILE_MAX_AGE_MS = 24L * 60L * 60L * 1000L

        fun sanitizeFileName(raw: String?): String {
            val cleaned = raw.orEmpty()
                .replace("\\", "_")
                .replace("/", "_")
                .replace("..", "_")
                .replace(Regex("[\\u0000-\\u001F\\u007F:*?\"<>|]"), "_")
                .trim()
                .trim('.')
            if (cleaned.isEmpty()) return "factor-file"
            return if (cleaned.length > 120) cleaned.takeLast(120) else cleaned
        }

        private fun sanitizeMimeType(raw: String?): String {
            val candidate = raw?.trim()?.substringBefore(';').orEmpty()
            return if (candidate.matches(Regex("^[a-zA-Z0-9.+\\-]+/[a-zA-Z0-9.+\\-]+$"))) {
                candidate
            } else {
                "application/octet-stream"
            }
        }
    }
}
