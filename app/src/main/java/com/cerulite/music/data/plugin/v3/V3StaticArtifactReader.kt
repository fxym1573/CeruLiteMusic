package com.cerulite.music.data.plugin.v3

import org.json.JSONException
import org.json.JSONObject

object V3StaticArtifactReader {
    /**
     * 供激活路径使用：manifest 走 JSONObject 正常解析；resources 绝不能交给 JSONObject——
     * 它含 ~1.5MB wasm base64，HotSwan 解释器下解析要 20+ 秒且会失败丢数据。
     * 这里只把 resources 的原始文本原样放进 artifactJson 的占位字段，
     * 由 [readResourcesFast] 用 indexOf 手工解析出 key/type/value。
     */
    fun read(code: String): String {
        val manifestText = extractObject(code, "exports.manifest")
            ?: throw IllegalArgumentException("插件中找不到 exports.manifest")
        // v3 的 manifest 是严格 JSON；澜音 v2 的 manifest 可能带未加引号的键/尾逗号等
        // JS 字面量写法，JSONObject 直接解析会失败，降级为规范化后再解析。
        val manifest = try {
            JSONObject(manifestText)
        } catch (e: JSONException) {
            JSONObject(normalizeJsLiteral(manifestText))
        }
        return JSONObject()
            .put("manifest", manifest)
            // 放一个空对象占位：project() 里的 JSONObject 不再碰 1.5MB base64。
            // 完整 resources 由 readResourcesFast() 单独解析后注入 descriptor。
            .put("resources", JSONObject())
            .put("modules", readObject(code, "exports.modules"))
            .toString()
    }

    /**
     * 用 indexOf 手工解析 exports.resources 文本，返回每个资源的 key/type/value。
     * 全程不逐字符遍历 base64（indexOf 是原生方法，即使在 HotSwan 解释器下也很快），
     * 且不做 JSONObject 大字符串解析。svg icon 的转义引号用 [stringEnd] 正确处理。
     */
    fun readResourcesFast(code: String): Map<String, V3ResourceDescriptor> {
        // 绝不用 extractObject 扫描 resources——它在 HotSwan 解释器下逐字符遍历 1.5MB 要 20+ 秒。
        // 全程 indexOf（原生方法）：定位 key → stringEnd 取 key → 定位内层 { → fieldValue 取 type/value。
        val marker = "exports.resources"
        val mi = code.indexOf(marker)
        if (mi < 0) return emptyMap()
        var i = code.indexOf('{', mi + marker.length)
        if (i < 0) return emptyMap()
        i++ // 跳过外层 {
        val result = linkedMapOf<String, V3ResourceDescriptor>()
        while (i < code.length) {
            while (i < code.length && (code[i] == ' ' || code[i] == '\n' || code[i] == '\r' || code[i] == '\t' || code[i] == ',')) i++
            if (i >= code.length || code[i] == '}') break
            if (code[i] != '"') { i++; continue }
            val keyEnd = stringEnd(code, i)
            if (keyEnd <= i + 1) break
            val key = code.substring(i + 1, keyEnd - 1)
            i = code.indexOf('{', keyEnd) // 该 key 对应的 {"type":...,"value":...}
            if (i < 0) break
            val objStart = i
            val objEnd = objectEndFast(code, i)
            result[key] = V3ResourceDescriptor(
                type = fieldValue(code, objStart, objEnd, "type"),
                value = fieldValue(code, objStart, objEnd, "value"),
            )
            i = objEnd + 1
        }
        return result
    }

    /** 返回结束引号之后一位；用 indexOf 跳，遇到转义引号（奇数个反斜杠）继续找。 */
    private fun stringEnd(text: String, quoteStart: Int): Int {
        var from = quoteStart + 1
        while (true) {
            val q = text.indexOf('"', from)
            if (q < 0) return text.length
            var bs = 0
            var k = q - 1
            while (k > quoteStart && text[k] == '\\') { bs++; k-- }
            if (bs % 2 == 0) return q + 1
            from = q + 1
        }
    }

    /** 找配对 '}'，跳过字符串内容，不逐字符遍历长字符串。 */
    private fun objectEndFast(text: String, open: Int): Int {
        var depth = 0
        var i = open
        while (i < text.length) {
            when (text[i]) {
                '"' -> i = stringEnd(text, i)
                '{' -> { depth++; i++ }
                '}' -> {
                    depth--
                    if (depth == 0) return i
                    i++
                }
                else -> i++
            }
        }
        return text.length - 1
    }

    /** 在 [start, end) 内取 "field":"value" 的 value 字符串。 */
    private fun fieldValue(text: String, start: Int, end: Int, field: String): String {
        val marker = "\"$field\""
        val m = text.indexOf(marker, start)
        if (m < 0 || m >= end) return ""
        var i = m + marker.length
        while (i < end && (text[i] == ' ' || text[i] == '\t' || text[i] == '\r' || text[i] == '\n' || text[i] == ':')) i++
        if (i >= end || text[i] != '"') return ""
        val vEnd = stringEnd(text, i)
        return text.substring(i + 1, minOf(vEnd - 1, text.length))
    }

    /**
     * 轻量读取：只解析 manifest / modules，跳过 exports.resources。
     * 插件源码里的 resources 含 ~1.5MB wasm base64，逐字符扫描+JSONObject 解析在
     * HotSwan 解释器里跑在主线程会卡 20+ 秒触发 ANR。UI 读取 importers/providers/config
     * 只需要 manifest，不需要 resources；播放用的完整 descriptor 仍走 read()。
     */
    fun readMetadata(code: String): String {
        val manifestText = extractObject(code, "exports.manifest", skipLongStrings = true)
            ?: throw IllegalArgumentException("插件中找不到 exports.manifest")
        val manifest = JSONObject(manifestText)
        return JSONObject()
            .put("manifest", manifest)
            .put("modules", readObject(code, "exports.modules", skipLongStrings = true))
            .toString()
    }

    /**
     * 把 JS 对象字面量规范化为严格 JSON，供 JSONObject 解析。
     * 澜音 v2 的 exports.manifest 混用了裸键、单引号字符串与尾逗号，v3 则是严格 JSON。
     * 仅在 JSONObject 直接解析失败时调用，逐字符处理并正确转义字符串内容。
     */
    private fun normalizeJsLiteral(src: String): String {
        val out = StringBuilder(src.length + 32)
        val container = mutableListOf<Char>()
        var i = 0
        val n = src.length
        var expectKey = false

        fun trimTrailingComma() {
            var k = out.length - 1
            while (k >= 0 && out[k].isWhitespace()) k--
            if (k >= 0 && out[k] == ',') out.setLength(k)
        }

        while (i < n) {
            val c = src[i]
            when {
                c == '\'' || c == '"' || c == '`' -> {
                    val quote = c
                    val sb = StringBuilder()
                    i++
                    while (i < n) {
                        val ch = src[i]
                        if (ch == '\\' && i + 1 < n) {
                            when (val nx = src[i + 1]) {
                                '\'' -> sb.append('\'')
                                '"' -> sb.append("\\\"")
                                '\\' -> sb.append("\\\\")
                                'n' -> sb.append("\\n")
                                'r' -> sb.append("\\r")
                                't' -> sb.append("\\t")
                                else -> { sb.append('\\'); sb.append(nx) }
                            }
                            i += 2
                        } else if (ch == quote) {
                            i++
                            break
                        } else if (ch == '"') {
                            sb.append("\\\""); i++
                        } else if (ch == '\n') {
                            sb.append("\\n"); i++
                        } else if (ch == '\r') {
                            i++
                        } else {
                            sb.append(ch); i++
                        }
                    }
                    out.append('"').append(sb).append('"')
                    expectKey = false
                }
                c == '{' -> { out.append('{'); container.add('{'); i++; expectKey = true }
                c == '[' -> { out.append('['); container.add('['); i++; expectKey = false }
                c == '}' || c == ']' -> {
                    trimTrailingComma()
                    out.append(c)
                    if (container.isNotEmpty()) container.removeAt(container.lastIndex)
                    i++; expectKey = false
                }
                c == ',' -> { out.append(','); i++; expectKey = container.lastOrNull() == '{' }
                c == ':' -> { out.append(':'); i++; expectKey = false }
                c.isWhitespace() -> i++
                else -> {
                    val start = i
                    while (i < n) {
                        val ch = src[i]
                        if (ch.isWhitespace() || ch in ",:{}[]'\"`") break
                        i++
                    }
                    val token = src.substring(start, i)
                    if (expectKey && container.lastOrNull() == '{') {
                        out.append('"').append(token).append('"')
                        expectKey = false
                    } else {
                        out.append(token)
                    }
                }
            }
        }
        return out.toString()
    }

    private fun readObject(code: String, marker: String, skipLongStrings: Boolean = false): JSONObject {
        val text = extractObject(code, marker, skipLongStrings) ?: return JSONObject()
        return try {
            JSONObject(text)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    /**
     * @param fastScanLongStrings true 时遇到超长字符串用 indexOf 直接跳到结尾（内容仍保留在
     * 最终 substring 里），避免 HotSwan 解释器逐字符遍历 1.49MB wasm base64。用于完整 read()，
     * 既保留 resources 的 base64 value 供 wasm 使用，又大幅加快解析。
     */
    private fun extractObject(
        code: String,
        marker: String,
        skipLongStrings: Boolean = false,
        fastScanLongStrings: Boolean = false,
    ): String? {
        val match = Regex(Regex.escape(marker) + "\\s*=\\s*\\{").find(code) ?: return null
        val start = match.range.last
        var depth = 0
        var inString = false
        var inTemplate = false
        var inLineComment = false
        var inBlockComment = false
        var escaped = false
        var quote = '\u0000'
        var index = start

        while (index < code.length) {
            val current = code[index]
            val next = if (index + 1 < code.length) code[index + 1] else '\u0000'

            if (inLineComment) {
                if (current == '\n' || current == '\r') inLineComment = false
                index++
                continue
            }
            if (inBlockComment) {
                if (current == '*' && next == '/') {
                    inBlockComment = false
                    index++
                }
                index++
                continue
            }
            if (inString) {
                // 快速扫描：遇到超长字符串（wasm base64 等）直接用 indexOf 跳到结尾。
                // 不修改 code，最终 substring 仍完整包含 base64（供 wasm 使用），只是不逐字符遍历。
                if (fastScanLongStrings && !escaped) {
                    val nextQuote = code.indexOf(quote, index)
                    if (nextQuote > index && nextQuote - index > 2000) {
                        index = nextQuote
                        inString = false
                        continue
                    }
                }
                // 轻量模式下：遇到超长字符串直接跳到结尾并视为丢弃（配合 readMetadata）。
                if (skipLongStrings && !escaped) {
                    val nextQuote = code.indexOf(quote, index)
                    if (nextQuote > index && nextQuote - index > 2000) {
                        index = nextQuote
                        inString = false
                        continue
                    }
                }
                if (escaped) {
                    escaped = false
                } else when (current) {
                    '\\' -> escaped = true
                    quote -> inString = false
                    else -> Unit
                }
                index++
                continue
            }
            if (inTemplate) {
                if (escaped) {
                    escaped = false
                } else if (current == '\\') {
                    escaped = true
                } else if (current == '`') {
                    inTemplate = false
                }
                index++
                continue
            }

            if (current == '/' && next == '/') {
                inLineComment = true
                index++
                index++
                continue
            }
            if (current == '/' && next == '*') {
                inBlockComment = true
                index++
                index++
                continue
            }
            if (current == '"' || current == '\'') {
                inString = true
                quote = current
                index++
                continue
            }
            if (current == '`') {
                inTemplate = true
                index++
                continue
            }
            if (current == '{') {
                depth++
            } else if (current == '}') {
                depth--
                if (depth == 0) return code.substring(start, index + 1)
            }
            index++
        }
        return null
    }
}
