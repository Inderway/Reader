package com.atoz.reader.domain.epub

import java.util.Locale

/** 章节文本里的图片引用（offset 为占位符在章节文本中的偏移）。 */
data class ExtractedImage(val offset: Int, val entryName: String)

private fun isCollapsibleSpace(c: Char): Boolean =
    c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000C'

private fun isTrimChar(c: Char): Boolean =
    c.isWhitespace() || c == '\u00A0' || c == '\u3000' || c == '\uFEFF'

/** 一段 XHTML 的提取结果：规范化后的文本（每行去首尾空白、丢弃空行）、锚点 id → 偏移、图片引用。 */
data class ExtractedHtml(
    val text: String,
    val anchors: Map<String, Int>,
    val images: List<ExtractedImage>,
)

/**
 * 手写单遍扫描器，把 XHTML 片段转成纯文本行 + 锚点 + 图片占位符。
 * 不依赖任何 Android API，可在 JVM 单测运行；对畸形 HTML 只跳过、不崩溃、不死循环。
 */
object HtmlTextExtractor {

    private val NAMED_ENTITIES: Map<String, String> = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to "\u00A0",
        "ensp" to "\u2002",
        "emsp" to "\u2003",
        "thinsp" to "\u2009",
        "mdash" to "\u2014",
        "ndash" to "\u2013",
        "hellip" to "\u2026",
        "ldquo" to "\u201C",
        "rdquo" to "\u201D",
        "lsquo" to "\u2018",
        "rsquo" to "\u2019",
        "middot" to "\u00B7",
        "copy" to "\u00A9",
        "reg" to "\u00AE",
        "trade" to "\u2122",
        "times" to "\u00D7",
        "divide" to "\u00F7",
        "laquo" to "\u00AB",
        "raquo" to "\u00BB",
        "bull" to "\u2022",
        "deg" to "\u00B0",
        "euro" to "\u20AC",
        "pound" to "\u00A3",
        "yen" to "\u00A5",
        "cent" to "\u00A2",
        "sect" to "\u00A7",
        "para" to "\u00B6",
        "plusmn" to "\u00B1",
        "frac12" to "\u00BD",
        "frac14" to "\u00BC",
        "frac34" to "\u00BE",
        "sup2" to "\u00B2",
        "sup3" to "\u00B3",
        "micro" to "\u00B5",
        "iexcl" to "\u00A1",
        "iquest" to "\u00BF",
        "shy" to "\u00AD",
        "permil" to "\u2030",
        "prime" to "\u2032",
        "Prime" to "\u2033",
        "larr" to "\u2190",
        "rarr" to "\u2192",
        "uarr" to "\u2191",
        "darr" to "\u2193",
        "harr" to "\u2194",
        "le" to "\u2264",
        "ge" to "\u2265",
        "ne" to "\u2260",
        "minus" to "\u2212",
        "infin" to "\u221E",
    )

    internal fun namedEntity(name: String): String? = NAMED_ENTITIES[name]

    private val BLOCK_TAGS: Set<String> = setOf(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6",
        "li", "ul", "ol", "blockquote", "tr", "td", "th", "table", "tbody", "thead", "tfoot", "caption",
        "section", "article", "header", "footer", "aside", "figure", "figcaption", "hr", "pre",
        "dd", "dt", "dl", "center", "main", "nav", "address", "body", "html",
        "form", "fieldset", "legend", "details", "summary", "hgroup", "menu", "dir",
    )

    // 整段内容都丢弃的标签：脚本/样式、注音重复内容（rt/rp）、head 里的 title 等元信息。
    private val SKIP_CONTENT_TAGS: Set<String> = setOf("script", "style", "rt", "rp", "head", "title", "noscript")

    private val IMAGE_TAGS: Set<String> = setOf("img", "image")

    private const val XLINK_NS = "http://www.w3.org/1999/xlink"

    fun extract(html: String, resolveImage: (String) -> String? = { null }): ExtractedHtml {
        val builder = TextBuilder()
        val length = html.length
        var index = 0

        while (index < length) {
            val lt = html.indexOf('<', index)
            if (lt < 0) {
                appendText(builder, html, index, length)
                break
            }
            if (lt > index) {
                appendText(builder, html, index, lt)
            }
            index = lt

            // 注释：整段跳过。
            if (html.startsWith("<!--", index)) {
                val end = html.indexOf("-->", index + 4)
                index = if (end < 0) length else end + 3
                continue
            }
            // CDATA：按规格跳过整段。
            if (html.startsWith("<![CDATA[", index)) {
                val end = html.indexOf("]]>", index + 9)
                index = if (end < 0) length else end + 3
                continue
            }
            // DOCTYPE / 其它声明 / <?xml ?>：整段跳过。
            if (html.startsWith("<!", index) || html.startsWith("<?", index)) {
                index = skipDeclaration(html, index)
                continue
            }
            // 末尾孤立的 '<'：直接丢弃。
            if (index + 1 >= length) break
            // '<' 后面不是标签名/结束标签/声明的起始字符（例如正文里的 "a < b"）：当普通文本。
            val next = html[index + 1]
            if (!(next.isLetter() || next == '/' || next == '!' || next == '?')) {
                builder.emitTextChar('<')
                index++
                continue
            }

            val tagEnd = findTagEnd(html, index)
            if (tagEnd < 0) {
                // 没有闭合 '>' 的残缺标签：丢弃到输入末尾，避免把标签内容当正文。
                break
            }

            val tag = parseTag(html, index, tagEnd)
            if (tag == null) {
                index = tagEnd
                continue
            }

            if (tag.closing) {
                if (tag.name == "br") {
                    builder.newline()
                } else if (tag.name in BLOCK_TAGS) {
                    builder.newline()
                }
                index = tagEnd
                continue
            }

            if (tag.name in SKIP_CONTENT_TAGS && !tag.selfClosing) {
                index = skipElement(html, tagEnd, tag.name)
                continue
            }

            val isBlock = tag.name in BLOCK_TAGS
            if (isBlock) builder.newline()

            val anchorIds = ArrayList<String>(2)
            tag.attrs["id"]?.trim()?.takeIf { it.isNotEmpty() }?.let { anchorIds.add(it) }
            if (tag.name == "a") {
                tag.attrs["name"]?.trim()?.takeIf { it.isNotEmpty() }?.let { anchorIds.add(it) }
            }

            val imageSrc = when {
                tag.name in IMAGE_TAGS || tag.name == "svg" -> pickImageHref(tag.attrs)
                else -> null
            }
            val resolvedImage = imageSrc?.let { src -> resolveImage(src) }
            if (resolvedImage != null) {
                val placeholderOffset = builder.emitImage(resolvedImage)
                for (id in anchorIds) builder.anchor(id, placeholderOffset)
            } else {
                for (id in anchorIds) builder.anchor(id, null)
            }

            if (tag.name == "br") builder.newline()
            index = tagEnd
        }

        return normalize(builder)
    }

    private fun pickImageHref(attrs: Map<String, String>): String? {
        val candidates = listOf(
            attrs["src"],
            attrs["xlink:href"],
            attrs["href"],
        )
        return candidates.firstOrNull { !it.isNullOrBlank() }?.trim()
    }

    /** 找开始标签结束位置（返回 '>' 之后的下标），跳过引号里的 '>'；找不到返回 -1。 */
    private fun findTagEnd(html: String, start: Int): Int {
        var index = start + 1
        var quote = '\u0000'
        while (index < html.length) {
            val c = html[index]
            if (quote != '\u0000') {
                if (c == quote) quote = '\u0000'
            } else if (c == '"' || c == '\'') {
                quote = c
            } else if (c == '>') {
                return index + 1
            }
            index++
        }
        return -1
    }

    private fun skipDeclaration(html: String, start: Int): Int {
        if (html.startsWith("<?", start)) {
            val end = html.indexOf("?>", start + 2)
            if (end >= 0) return end + 2
            val gt = html.indexOf('>', start + 2)
            return if (gt >= 0) gt + 1 else html.length
        }
        var index = start + 2
        var quote = '\u0000'
        var bracketDepth = 0
        while (index < html.length) {
            val c = html[index]
            if (quote != '\u0000') {
                if (c == quote) quote = '\u0000'
            } else {
                when (c) {
                    '"', '\'' -> quote = c
                    '[' -> bracketDepth++
                    ']' -> if (bracketDepth > 0) bracketDepth--
                    '>' -> if (bracketDepth == 0) return index + 1
                }
            }
            index++
        }
        return html.length
    }

    /** 找到 </tag ...> 并返回其结束下标；找不到返回 html.length（跳过剩余全部内容）。 */
    private fun skipElement(html: String, contentStart: Int, tag: String): Int {
        val needle = "</$tag"
        var searchFrom = contentStart
        while (true) {
            val found = indexOfIgnoreCase(html, needle, searchFrom)
            if (found < 0) return html.length
            val after = found + needle.length
            if (after >= html.length || html[after] == '>' || html[after] == '/' || html[after].isWhitespace()) {
                val gt = html.indexOf('>', after)
                return if (gt < 0) html.length else gt + 1
            }
            searchFrom = found + 2
        }
    }

    private fun indexOfIgnoreCase(text: String, needle: String, from: Int): Int {
        if (needle.isEmpty()) return from
        val last = text.length - needle.length
        var index = from
        while (index <= last) {
            if (text.regionMatches(index, needle, 0, needle.length, ignoreCase = true)) return index
            index++
        }
        return -1
    }

    private data class TagInfo(
        val name: String,
        val closing: Boolean,
        val selfClosing: Boolean,
        val attrs: Map<String, String>,
    )

    private fun parseTag(html: String, start: Int, tagEnd: Int): TagInfo? {
        val end = tagEnd - 1 // '>' 的下标
        var index = start + 1
        var closing = false
        if (index < end && html[index] == '/') {
            closing = true
            index++
        }
        while (index < end && html[index].isWhitespace()) index++
        val nameStart = index
        while (index < end && !html[index].isWhitespace() && html[index] != '/' && html[index] != '>') index++
        if (index == nameStart) return null
        val name = html.substring(nameStart, index).lowercase(Locale.ROOT)
        val attrs = HashMap<String, String>()
        val selfClosing = end > start && html[end - 1] == '/'
        while (index < end) {
            while (index < end && html[index].isWhitespace()) index++
            if (index >= end) break
            if (html[index] == '/') {
                index++
                continue
            }
            val attrStart = index
            while (index < end && !html[index].isWhitespace() && html[index] != '=' && html[index] != '/') index++
            if (index == attrStart) {
                index++
                continue
            }
            val attrName = html.substring(attrStart, index).lowercase(Locale.ROOT)
            while (index < end && html[index].isWhitespace()) index++
            var value = ""
            if (index < end && html[index] == '=') {
                index++
                while (index < end && html[index].isWhitespace()) index++
                if (index < end && (html[index] == '"' || html[index] == '\'')) {
                    val quote = html[index]
                    index++
                    val valueStart = index
                    while (index < end && html[index] != quote) index++
                    value = decodeEntities(html.substring(valueStart, index))
                    if (index < end && html[index] == quote) index++
                } else {
                    val valueStart = index
                    while (index < end && !html[index].isWhitespace() && !(html[index] == '/' && index == end - 1)) {
                        index++
                    }
                    value = decodeEntities(html.substring(valueStart, index))
                }
            }
            if (attrName !in attrs) attrs[attrName] = value
        }
        return TagInfo(name = name, closing = closing, selfClosing = selfClosing, attrs = attrs)
    }

    private fun appendText(builder: TextBuilder, html: String, start: Int, end: Int) {
        var index = start
        while (index < end) {
            val c = html[index]
            if (c == '&') {
                val decoded = decodeEntityAt(html, index, end)
                if (decoded != null) {
                    val (text, next) = decoded
                    if (text.length == 1 && isCollapsibleSpace(text[0])) {
                        builder.emitTextChar(text[0])
                    } else {
                        builder.emitLiteral(text)
                    }
                    index = next
                    continue
                }
            }
            builder.emitTextChar(c)
            index++
        }
    }

    private fun decodeEntities(text: String): String {
        if ('&' !in text) return text
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val c = text[index]
            if (c == '&') {
                val decoded = decodeEntityAt(text, index, text.length)
                if (decoded != null) {
                    out.append(decoded.first)
                    index = decoded.second
                    continue
                }
            }
            out.append(c)
            index++
        }
        return out.toString()
    }

    /** 在 [start, end) 内的 start 位置尝试解析实体，返回（解码文本，实体结束后的下标）；未知/不合法返回 null（原样保留）。 */
    private fun decodeEntityAt(text: String, start: Int, end: Int): Pair<String, Int>? {
        if (text[start] != '&') return null
        var index = start + 1
        if (index >= end) return null
        if (text[index] == '#') {
            index++
            val hex = index < end && (text[index] == 'x' || text[index] == 'X')
            if (hex) index++
            val digitsStart = index
            if (hex) {
                while (index < end && index - digitsStart < 8 && isHexDigit(text[index])) index++
            } else {
                while (index < end && index - digitsStart < 10 && text[index] in '0'..'9') index++
            }
            if (index == digitsStart || index >= end || text[index] != ';') return null
            val value = text.substring(digitsStart, index).toIntOrNull(if (hex) 16 else 10) ?: return null
            val decoded = if (value > 0 && value <= 0x10FFFF && value !in 0xD800..0xDFFF) {
                String(Character.toChars(value))
            } else {
                "\uFFFD"
            }
            return decoded to index + 1
        }
        val nameStart = index
        while (index < end && index - nameStart < 32 && (text[index].isLetterOrDigit())) index++
        if (index == nameStart || index >= end || text[index] != ';') return null
        val name = text.substring(nameStart, index)
        val mapped = NAMED_ENTITIES[name] ?: return null
        return mapped to index + 1
    }

    private fun isHexDigit(c: Char): Boolean =
        c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    /** 先把内容写入原始缓冲并记录锚点/图片的原始偏移，全部扫描完再统一按行裁剪、丢弃空行并换算偏移。 */
    private class TextBuilder {
        val raw = StringBuilder()
        val rawAnchors = LinkedHashMap<String, Int>()
        val rawImages = ArrayList<ExtractedImage>()
        private var pendingSpace = false

        fun newline() {
            pendingSpace = false
            if (raw.isNotEmpty() && raw[raw.length - 1] != '\n') raw.append('\n')
        }

        fun emitTextChar(c: Char) {
            if (isCollapsibleSpace(c)) {
                if (raw.isNotEmpty() && raw[raw.length - 1] != '\n') pendingSpace = true
                return
            }
            flushPendingSpace()
            raw.append(c)
        }

        fun emitLiteral(text: String) {
            if (text.isEmpty()) return
            flushPendingSpace()
            raw.append(text)
        }

        fun emitImage(entryName: String): Int {
            pendingSpace = false
            if (raw.isNotEmpty() && raw[raw.length - 1] != '\n') raw.append('\n')
            val offset = raw.length
            raw.append(EPUB_IMAGE_PLACEHOLDER)
            rawImages.add(ExtractedImage(offset, entryName))
            raw.append('\n')
            return offset
        }

        fun anchor(id: String, atOffset: Int?) {
            if (id.isEmpty() || id in rawAnchors) return
            rawAnchors[id] = atOffset ?: raw.length
        }

        private fun flushPendingSpace() {
            if (pendingSpace) {
                if (raw.isNotEmpty() && raw[raw.length - 1] != '\n') raw.append(' ')
                pendingSpace = false
            }
        }
    }

    private class RawLine(
        val rawStart: Int,
        val rawEnd: Int,
        val trimStart: Int,
        val trimEnd: Int,
        val kept: Boolean,
        var finalStart: Int = 0,
    )

    private fun normalize(builder: TextBuilder): ExtractedHtml {
        val raw = builder.raw
        val rawLength = raw.length
        val lines = ArrayList<RawLine>()
        var lineStart = 0
        while (true) {
            var lineEnd = lineStart
            while (lineEnd < rawLength && raw[lineEnd] != '\n') lineEnd++
            var trimStart = lineStart
            var trimEnd = lineEnd
            while (trimStart < trimEnd && isTrimChar(raw[trimStart])) trimStart++
            while (trimEnd > trimStart && isTrimChar(raw[trimEnd - 1])) trimEnd--
            lines.add(RawLine(lineStart, lineEnd, trimStart, trimEnd, kept = trimEnd > trimStart))
            if (lineEnd >= rawLength) break
            lineStart = lineEnd + 1
        }

        val out = StringBuilder(rawLength)
        val keptStarts = IntArray(lines.size) { -1 }
        for (i in lines.indices) {
            val line = lines[i]
            if (!line.kept) continue
            if (out.isNotEmpty()) out.append('\n')
            keptStarts[i] = out.length
            line.finalStart = out.length
            out.append(raw, line.trimStart, line.trimEnd)
        }
        // 被丢弃的空行上的锚点：映射到其后第一个保留行的起点；末尾则映射到文本末尾。
        var nextStart = out.length
        for (i in lines.indices.reversed()) {
            val line = lines[i]
            if (line.kept) {
                nextStart = keptStarts[i]
            } else {
                line.finalStart = nextStart
            }
        }

        fun mapOffset(offset: Int): Int {
            if (lines.isEmpty()) return 0
            if (offset >= rawLength) return out.length
            var low = 0
            var high = lines.size - 1
            var found = 0
            while (low <= high) {
                val mid = (low + high) ushr 1
                if (lines[mid].rawStart <= offset) {
                    found = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
            val line = lines[found]
            if (offset > line.rawEnd) {
                return if (found + 1 < lines.size) lines[found + 1].finalStart else out.length
            }
            if (!line.kept) return line.finalStart
            val clamped = offset.coerceIn(line.trimStart, line.trimEnd)
            return line.finalStart + (clamped - line.trimStart)
        }

        val anchors = LinkedHashMap<String, Int>(builder.rawAnchors.size)
        for ((id, offset) in builder.rawAnchors) {
            anchors[id] = mapOffset(offset)
        }
        val images = builder.rawImages.map { ExtractedImage(mapOffset(it.offset), it.entryName) }
        return ExtractedHtml(out.toString(), anchors, images)
    }
}
