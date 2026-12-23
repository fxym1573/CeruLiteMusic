package com.cerulite.music.data

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Minimal WebDAV client based on OkHttp.
 *
 * OkHttp is used instead of HttpURLConnection because the latter enforces a
 * hard-coded whitelist of HTTP methods (GET/POST/PUT/...) and rejects WebDAV
 * methods such as PROPFIND and MKCOL before the request reaches the network.
 */
class WebDavClient(
    private val baseUrl: String,
    private val username: String,
    private val password: String,
) {
    /** dir = WebDAV directory the file lives in (without leading slash). */
    data class RemoteFile(val name: String, val size: Long, val modified: String, val dir: String)

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun normalizeBase(): String {
        var url = baseUrl.trim()
        while (url.endsWith("/")) url = url.dropLast(1)
        return url
    }

    private fun urlFor(path: String): String {
        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        return normalizeBase() + normalizedPath
    }

    private fun request(path: String, method: String, body: okhttp3.RequestBody? = null): Request.Builder =
        Request.Builder()
            .url(urlFor(path))
            .header("Authorization", Credentials.basic(username, password))
            .method(method, body)

    /** Ensure the remote backup directory exists. Returns true if usable. */
    fun ensureDirectory(path: String): Boolean = try {
        client.newCall(request(path, "MKCOL").build()).execute().use { response ->
            val code = response.code
            // 201 Created / 200 / 207 Multi-Status / 405 Already Exists
            code == 201 || code == 200 || code == 207 || code == 405
        }
    } catch (e: Exception) {
        false
    }

    /** Upload a local file. 2xx => success. */
    fun upload(path: String, source: File): UploadResult = try {
        val body = source.asRequestBody("application/json; charset=utf-8".toMediaType())
        client.newCall(request(path, "PUT", body).build()).execute().use { response ->
            val code = response.code
            if (code in 200..299) {
                UploadResult(true, "HTTP $code")
            } else {
                UploadResult(false, "HTTP $code")
            }
        }
    } catch (e: Exception) {
        UploadResult(false, e.message ?: e.javaClass.simpleName)
    }

    data class UploadResult(val success: Boolean, val detail: String)

    /** Download a remote file to local path. */
    fun download(path: String, target: File): Boolean = try {
        client.newCall(request(path, "GET").build()).execute().use { response ->
            if (response.code !in 200..299) {
                false
            } else {
                val body = response.body ?: return false
                target.parentFile?.mkdirs()
                BufferedOutputStream(FileOutputStream(target)).use { out ->
                    body.byteStream().use { input -> input.copyTo(out) }
                }
                true
            }
        }
    } catch (e: Exception) {
        false
    }

    fun delete(path: String): Boolean = try {
        client.newCall(request(path, "DELETE").build()).execute().use { it.code in 200..299 }
    } catch (e: Exception) {
        false
    }

    /** List .json backup files directly inside the app's WebDAV backup directory. */
    fun list(): List<RemoteFile> {
        val body = "".toRequestBody("application/xml; charset=utf-8".toMediaType())
        val req = request(BACKUP_DIR, "PROPFIND", body)
            .header("Depth", "1")
            .build()
        client.newCall(req).execute().use { response ->
            if (response.code !in 200..299) {
                throw IOException("WebDAV PROPFIND HTTP ${response.code}")
            }
            val xml = response.body?.string().orEmpty()
            return parsePropfind(xml, BACKUP_DIR.trim('/'))
        }
    }

    /** Result of a connection test: HTTP code (0 when no response) and detail. */
    data class ConnectionResult(val success: Boolean, val code: Int, val detail: String)

    /**
     * Verify credentials / connectivity against the actual backup directory.
     *
     * Probes the real backup directory rather than the server root: many
     * providers answer 2xx on "/" even when the configured base path is wrong
     * (e.g. missing "/dav/"), which would falsely report success. PROPFIND on
     * the backup directory returns the true result (207 when reachable, 404/410
     * when the path is wrong).
     */
    fun checkConnectionDetailed(): ConnectionResult = try {
        val body = "".toRequestBody("application/xml; charset=utf-8".toMediaType())
        val req = request(BACKUP_DIR, "PROPFIND", body)
            .header("Depth", "0")
            .build()
        client.newCall(req).execute().use { response ->
            val code = response.code
            when {
                code in 200..299 -> ConnectionResult(true, code, "HTTP $code")
                // 404/409: directory not created yet. Try to create it, just
                // like a real backup does, so a fresh-but-correct config passes.
                code == 404 || code == 409 -> {
                    val mkcol = client.newCall(request(BACKUP_DIR, "MKCOL").build()).execute()
                    mkcol.use {
                        val mkCode = it.code
                        val ok = mkCode == 201 || mkCode == 200 || mkCode == 207 || mkCode == 405
                        ConnectionResult(ok, mkCode, "HTTP $mkCode")
                    }
                }
                else -> ConnectionResult(false, code, "HTTP $code")
            }
        }
    } catch (e: Exception) {
        ConnectionResult(false, 0, e.message ?: e.javaClass.simpleName)
    }

    private fun parsePropfind(xml: String, dirLabel: String): List<RemoteFile> {
        val result = mutableListOf<RemoteFile>()
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        try {
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        } catch (_: Exception) {
            // Android's built-in parser does not implement these features.
        }
        val doc = factory.newDocumentBuilder()
            .parse(xml.byteInputStream(StandardCharsets.UTF_8))
        val responses = doc.getElementsByTagNameNS("DAV:", "response")

        for (i in 0 until responses.length) {
            val response = responses.item(i)
            var href = ""
            var size = 0L
            var modified = ""
            val children = response.childNodes
            for (j in 0 until children.length) {
                val node = children.item(j)
                if (node is org.w3c.dom.Element && node.localName == "href") {
                    href = node.textContent
                }
            }
            val descendants = (response as org.w3c.dom.Element).getElementsByTagName("*")
            for (k in 0 until descendants.length) {
                val node = descendants.item(k)
                if (node !is org.w3c.dom.Element) continue
                when (node.localName ?: node.nodeName) {
                    "getcontentlength" -> if (size == 0L) size = node.textContent.trim().toLongOrNull() ?: 0L
                    "getlastmodified" -> if (modified.isBlank()) modified = node.textContent?.trim().orEmpty()
                }
            }
            if (href.isBlank()) continue
            val decoded = runCatching { URLDecoder.decode(href, "UTF-8") }.getOrDefault(href)
            val name = decoded.trim().substringAfterLast('/')
            if (name.isBlank()) continue
            if (!name.endsWith(".json", ignoreCase = true)) continue
            if (!name.contains("backup", ignoreCase = true)) continue
            if (name.startsWith(BackupManager.SAFETY_PREFIX)) continue
            result.add(RemoteFile(name, size, modified, dirLabel))
        }
        return result
    }

    companion object {
        /** 云端备份文件夹名：应用名。 */
        const val BACKUP_DIR = "/Ceru Lite"

        fun isConfigured(url: String, username: String, password: String): Boolean =
            url.isNotBlank() && username.isNotBlank() && password.isNotBlank()
    }
}
