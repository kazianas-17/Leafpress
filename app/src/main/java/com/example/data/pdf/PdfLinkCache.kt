package com.example.data.pdf

import android.content.Context
import android.net.Uri
import android.util.LruCache
import com.leafpress.app.engine.PdfNativeBridge
import com.leafpress.app.engine.PdfPageLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * In-memory LRU cache + temp-file resolver for native PDF hyperlink extraction via [PdfNativeBridge].
 */
class PdfLinkCache(private val context: Context) {

    private val linkCache = LruCache<String, List<PdfPageLink>>(64)
    private val localFileCache = mutableMapOf<String, File>()

    suspend fun getPageLinks(uriString: String, pageIndex: Int): List<PdfPageLink> =
        withContext(Dispatchers.IO) {
            if (!PdfNativeBridge.isAvailable) return@withContext emptyList()
            val cacheKey = "${uriString.hashCode()}_$pageIndex"
            linkCache.get(cacheKey)?.let { return@withContext it }

            val file = resolveReadableFile(uriString) ?: return@withContext emptyList()
            val links = PdfNativeBridge.getPageLinks(file, pageIndex)
            linkCache.put(cacheKey, links)
            links
        }

    fun clearForUri(uriString: String) {
        val prefix = "${uriString.hashCode()}_"
        val snapshot = linkCache.snapshot()
        for (key in snapshot.keys) {
            if (key.startsWith(prefix)) {
                linkCache.remove(key)
            }
        }
        synchronized(localFileCache) {
            localFileCache.remove(uriString)?.let { f ->
                if (f.absolutePath.startsWith(context.cacheDir.absolutePath)) {
                    f.delete()
                }
            }
        }
    }

    private fun resolveReadableFile(uriString: String): File? {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file" || uri.scheme == null) {
            val f = File(uri.path ?: uriString)
            return f.takeIf { it.exists() && it.isFile }
        }
        synchronized(localFileCache) {
            localFileCache[uriString]?.takeIf { it.exists() && it.length() > 0L }?.let { return it }
        }
        return runCatching {
            val dir = File(context.cacheDir, "pdf_links_tmp").apply { mkdirs() }
            val hash = MessageDigest.getInstance("SHA-256")
                .digest(uriString.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(20)
            val temp = File(dir, "links_$hash.pdf")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(temp).use { out ->
                    input.copyTo(out)
                    out.flush()
                }
            } ?: return null
            if (temp.length() == 0L) {
                temp.delete()
                return null
            }
            synchronized(localFileCache) {
                localFileCache[uriString] = temp
            }
            temp
        }.getOrNull()
    }
}
