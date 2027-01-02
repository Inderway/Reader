package com.atoz.reader.domain.epub

import com.atoz.reader.domain.model.TocItem
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.ErrorHandler
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import java.io.ByteArrayInputStream
import java.io.File
import java.io.StringReader
import java.util.Collections
import java.util.Locale
import java.util.zip.ZipFile
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory

/**
 * EPUB 解析：container.xml → OPF（metadata/manifest/spine）→ 按 spine 提取章节文本/锚点/图片 → 目录（nav.xhtml 优先，NCX 兜底）。
 * 纯 Kotlin/JDK（仅 javax.xml + java.util.zip），不依赖 Android API，可在 JVM 单测运行。
 */
object EpubParser {

    private const val CONTAINER_ENTRY = "META-INF/container.xml"
    private const val ENCRYPTION_ENTRY = "META-INF/encryption.xml"
    private const val EPUB_OPS_NS = "http://www.idpf.org/2007/ops"

    private val WHITESPACE_REGEX = Regex("[\\s\\u00A0\\u3000]+")
    private val TOKEN_SPLIT_REGEX = Regex("\\s+")
    private val ENTITY_NAME_REGEX = Regex("&([A-Za-z][A-Za-z0-9]{1,31});")

    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "svg")
    private val FONT_EXTENSIONS = setOf("ttf", "otf", "ttc", "woff", "woff2")

    /** 打开文件并解析；不是 zip / 读取失败统一抛 [EpubFormatException]。 */
    fun parse(file: File): EpubDocument {
        if (!file.isFile) throw EpubFormatException("EPUB 文件不存在")
        val zip = try {
            ZipFile(file)
        } catch (e: Exception) {
            throw EpubFormatException("不是有效的 EPUB（ZIP）文件")
        }
        return try {
            zip.use { parse(it) }
        } catch (e: EpubFormatException) {
            throw e
        } catch (e: Exception) {
            throw EpubFormatException("EPUB 读取失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun parse(zip: ZipFile): EpubDocument {
        try {
            val lookup = lookupOf(zip)
            val opfPath = readOpfPath(zip, lookup)
            val pkg = parsePackage(zip, lookup, opfPath)
            verifyEncryption(zip, lookup, pkg)
            val chapters = extractChapters(zip, lookup, pkg)
            val toc = parseToc(zip, lookup, pkg, chapters)
            return EpubDocument(
                text = chapters.text,
                toc = toc,
                title = pkg.title,
                coverEntry = pkg.coverEntry,
                images = chapters.images,
            )
        } catch (e: EpubFormatException) {
            throw e
        } catch (e: Exception) {
            throw EpubFormatException("EPUB 解析失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 只读 container.xml + OPF 的 dc:title（加书架时用，避免整本解压）；任何失败返回 null。 */
    fun readTitle(zip: ZipFile): String? {
        return try {
            val lookup = lookupOf(zip)
            val opfPath = readOpfPath(zip, lookup)
            val doc = parseXmlBytes(requireEntryBytes(zip, lookup, opfPath, "OPF"), "OPF")
            val root = doc.documentElement ?: return null
            directChildElements(root, "metadata").firstOrNull()?.let { extractTitle(it) }
        } catch (_: Exception) {
            null
        }
    }

    /** 只读 container.xml + OPF 找封面条目名；任何失败返回 null。 */
    fun readCoverEntry(zip: ZipFile): String? {
        return try {
            val lookup = lookupOf(zip)
            val opfPath = readOpfPath(zip, lookup)
            val doc = parseXmlBytes(requireEntryBytes(zip, lookup, opfPath, "OPF"), "OPF")
            val root = doc.documentElement ?: return null
            val metadata = directChildElements(root, "metadata").firstOrNull()
            val manifest = parseManifestItems(doc, lookup, opfPath)
            val metaCoverId = metadata?.let { extractCoverMetaId(it) }
            resolveCoverEntry(manifest, metaCoverId, lookup)
        } catch (_: Exception) {
            null
        }
    }

    // ---------------- OPF / package ----------------

    private class ManifestItem(
        val id: String,
        val entryPath: String,
        val mediaType: String,
        val properties: Set<String>,
    )

    private class PackageInfo(
        val opfPath: String,
        val title: String?,
        val manifest: Map<String, ManifestItem>,
        val spine: List<ManifestItem>,
        val coverEntry: String?,
        val navItem: ManifestItem?,
        val ncxItem: ManifestItem?,
    )

    private fun lookupOf(zip: ZipFile): EntryLookup =
        EntryLookup(Collections.list(zip.entries()).map { it.name })

    private fun readOpfPath(zip: ZipFile, lookup: EntryLookup): String {
        val containerEntry = lookup.find(CONTAINER_ENTRY)
            ?: throw EpubFormatException("不是有效的 EPUB：缺少 META-INF/container.xml")
        val bytes = readEntryBytes(zip, containerEntry)
            ?: throw EpubFormatException("无法读取 META-INF/container.xml")
        val doc = parseXmlBytes(bytes, "container.xml")
        val root = doc.documentElement ?: throw EpubFormatException("container.xml 解析失败")
        val rootfiles = if (elementName(root) == "rootfile") listOf(root) else descendants(root, "rootfile")
        if (rootfiles.isEmpty()) throw EpubFormatException("container.xml 缺少 rootfile")
        val preferred = rootfiles.firstOrNull {
            attr(it, "media-type").trim().equals("application/oebps-package+xml", ignoreCase = true) &&
                attr(it, "full-path").isNotBlank()
        } ?: rootfiles.firstOrNull { attr(it, "full-path").isNotBlank() }
        val fullPath = preferred?.let { attr(it, "full-path").trim() }
            ?: throw EpubFormatException("container.xml 缺少 OPF 路径")
        val resolved = EpubPaths.resolve("", fullPath)?.path
            ?: throw EpubFormatException("OPF 路径不合法")
        return lookup.find(resolved) ?: throw EpubFormatException("EPUB 缺少 OPF 文件")
    }

    private fun parseManifestItems(doc: Document, lookup: EntryLookup, opfPath: String): LinkedHashMap<String, ManifestItem> {
        val root = doc.documentElement ?: return LinkedHashMap()
        val manifestElement = directChildElements(root, "manifest").firstOrNull() ?: return LinkedHashMap()
        val baseDir = EpubPaths.directoryOf(opfPath)
        val manifest = LinkedHashMap<String, ManifestItem>()
        for (itemElement in directChildElements(manifestElement, "item")) {
            val id = attr(itemElement, "id").trim()
            val href = attr(itemElement, "href").trim()
            if (id.isEmpty() || href.isEmpty()) continue
            val resolved = EpubPaths.resolve(baseDir, href)?.path ?: continue
            val entryPath = lookup.find(resolved) ?: resolved
            val mediaType = attr(itemElement, "media-type").trim()
            val properties = attr(itemElement, "properties")
                .split(TOKEN_SPLIT_REGEX)
                .filter { it.isNotEmpty() }
                .toSet()
            if (id !in manifest) {
                manifest[id] = ManifestItem(id, entryPath, mediaType, properties)
            }
        }
        return manifest
    }

    private fun parsePackage(zip: ZipFile, lookup: EntryLookup, opfPath: String): PackageInfo {
        val doc = parseXmlBytes(requireEntryBytes(zip, lookup, opfPath, "OPF"), "OPF")
        val root = doc.documentElement ?: throw EpubFormatException("OPF 解析失败")
        val metadata = directChildElements(root, "metadata").firstOrNull()
        val manifestElement = directChildElements(root, "manifest").firstOrNull()
            ?: throw EpubFormatException("OPF 缺少 manifest")
        val manifest = parseManifestItems(doc, lookup, opfPath)
        val title = metadata?.let { extractTitle(it) }
        val metaCoverId = metadata?.let { extractCoverMetaId(it) }

        val spineElement = directChildElements(root, "spine").firstOrNull()
            ?: throw EpubFormatException("OPF 缺少 spine")
        val spine = ArrayList<ManifestItem>()
        for (itemref in directChildElements(spineElement, "itemref")) {
            val idref = attr(itemref, "idref").trim()
            manifest[idref]?.let { spine.add(it) }
        }
        if (spine.isEmpty()) throw EpubFormatException("EPUB 缺少正文内容")

        val coverEntry = resolveCoverEntry(manifest, metaCoverId, lookup)
        val navItem = manifest.values.firstOrNull { "nav" in it.properties }
        val spineTocId = attr(spineElement, "toc").trim()
        val ncxItem = (if (spineTocId.isNotEmpty()) manifest[spineTocId] else null)
            ?: manifest.values.firstOrNull { it.mediaType.equals("application/x-dtbncx+xml", ignoreCase = true) }
        return PackageInfo(
            opfPath = opfPath,
            title = title,
            manifest = manifest,
            spine = spine,
            coverEntry = coverEntry,
            navItem = navItem,
            ncxItem = ncxItem,
        )
    }

    private fun extractTitle(metadata: Element): String? {
        val titles = descendants(metadata, "title")
        for (element in titles) {
            val text = collapseWhitespace(element.textContent.orEmpty())
            if (text.isNotEmpty()) return text
        }
        return null
    }

    private fun extractCoverMetaId(metadata: Element): String? {
        for (meta in directChildElements(metadata, "meta")) {
            if (attr(meta, "name").trim().equals("cover", ignoreCase = true)) {
                val content = attr(meta, "content").trim()
                if (content.isNotEmpty()) return content
            }
        }
        return null
    }

    private fun resolveCoverEntry(manifest: Map<String, ManifestItem>, metaCoverId: String?, lookup: EntryLookup): String? {
        val item = manifest.values.firstOrNull { "cover-image" in it.properties }
            ?: metaCoverId?.let { manifest[it] }
            ?: return null
        return lookup.find(item.entryPath)
    }

    // ---------------- encryption.xml（DRM 检查） ----------------

    private fun verifyEncryption(zip: ZipFile, lookup: EntryLookup, pkg: PackageInfo) {
        val encryptionEntry = lookup.find(ENCRYPTION_ENTRY) ?: return
        val bytes = readEntryBytes(zip, encryptionEntry)
            ?: throw EpubFormatException("EPUB 受加密保护，无法读取正文")
        val doc = parseXmlBytes(bytes, "encryption.xml")
        val root = doc.documentElement ?: throw EpubFormatException("EPUB 受加密保护，无法读取正文")
        val encryptedList = ArrayList<Element>()
        if (elementName(root) == "encrypteddata") encryptedList.add(root)
        encryptedList.addAll(descendants(root, "encrypteddata"))
        if (encryptedList.isEmpty()) return

        val manifestByEntry = pkg.manifest.values.associateBy { it.entryPath }
        for (encrypted in encryptedList) {
            val method = firstDescendant(encrypted, "encryptionmethod")?.let { attr(it, "Algorithm") }
                ?: attr(encrypted, "Algorithm")
            val methodLower = method.lowercase(Locale.ROOT)
            val isFontObfuscation = methodLower.contains("embedding") || methodLower.contains("pdf/enc#rc")
            val refs = descendants(encrypted, "cipherreference")
                .map { attr(it, "URI").trim() }
                .filter { it.isNotEmpty() }
            val onlyFonts = refs.isNotEmpty() && refs.all { uri ->
                val resolved = EpubPaths.resolve("", uri)?.path?.let { lookup.find(it) } ?: return@all false
                val mediaType = manifestByEntry[resolved]?.mediaType?.lowercase(Locale.ROOT).orEmpty()
                mediaType.contains("font") || extensionOf(resolved) in FONT_EXTENSIONS
            }
            if (isFontObfuscation && onlyFonts) continue
            throw EpubFormatException("EPUB 受加密保护，无法读取正文")
        }
    }

    // ---------------- 章节提取 ----------------

    private class ChaptersResult(
        val text: String,
        val spineStarts: IntArray,
        val spineAnchors: List<Map<String, Int>>,
        val images: List<EpubImageRef>,
    )

    private class ChapterContent(
        val text: String,
        val anchors: Map<String, Int>,
        val images: List<ExtractedImage>,
    )

    private fun extractChapters(zip: ZipFile, lookup: EntryLookup, pkg: PackageInfo): ChaptersResult {
        val manifestByEntry = pkg.manifest.values.associateBy { it.entryPath }
        val textBuilder = StringBuilder()
        val spineStarts = IntArray(pkg.spine.size)
        val spineAnchors = ArrayList<Map<String, Int>>(pkg.spine.size)
        val allImages = ArrayList<EpubImageRef>()

        for ((spineIndex, item) in pkg.spine.withIndex()) {
            val entryName = lookup.find(item.entryPath)
            val chapter = if (entryName == null) {
                ChapterContent("", emptyMap(), emptyList())
            } else {
                val bytes = readEntryBytes(zip, entryName)
                if (bytes == null) {
                    ChapterContent("", emptyMap(), emptyList())
                } else {
                    val html = decodeText(bytes)
                    val baseDir = EpubPaths.directoryOf(entryName)
                    val extracted = HtmlTextExtractor.extract(html) { src ->
                        resolveChapterImage(src, baseDir, entryName, lookup, manifestByEntry)
                    }
                    indentChapter(extracted)
                }
            }

            if (spineIndex > 0 && chapter.text.isNotEmpty() && textBuilder.isNotEmpty()) {
                textBuilder.append('\n')
            }
            val start = textBuilder.length
            spineStarts[spineIndex] = start
            textBuilder.append(chapter.text)
            spineAnchors.add(chapter.anchors)
            for (image in chapter.images) {
                allImages.add(EpubImageRef(offset = start + image.offset, entryName = image.entryName))
            }
        }
        return ChaptersResult(
            text = textBuilder.toString(),
            spineStarts = spineStarts,
            spineAnchors = spineAnchors,
            images = allImages,
        )
    }

    private fun resolveChapterImage(
        rawSrc: String,
        baseDir: String,
        chapterEntry: String,
        lookup: EntryLookup,
        manifestByEntry: Map<String, ManifestItem>,
    ): String? {
        val resolved = EpubPaths.resolve(baseDir, rawSrc) ?: return null
        if (resolved.path.isEmpty()) return null
        val actual = lookup.find(resolved.path) ?: return null
        if (actual == chapterEntry) return null
        val mediaType = manifestByEntry[actual]?.mediaType?.lowercase(Locale.ROOT)
        val isImage = mediaType?.startsWith("image/") == true || extensionOf(actual) in IMAGE_EXTENSIONS
        return if (isImage) actual else null
    }

    /** 每个非图片行前加两个全角空格，并把锚点/图片偏移换算到加缩进后的章节文本坐标。 */
    private fun indentChapter(extracted: ExtractedHtml): ChapterContent {
        val raw = extracted.text
        if (raw.isEmpty()) return ChapterContent("", emptyMap(), emptyList())
        val lines = raw.split('\n')
        val indentLength = EPUB_PARAGRAPH_INDENT.length
        val out = StringBuilder(raw.length + lines.size * indentLength)
        val oldStarts = IntArray(lines.size)
        val newStarts = IntArray(lines.size)
        val isImageLine = BooleanArray(lines.size)
        var oldPos = 0
        for ((index, line) in lines.withIndex()) {
            oldStarts[index] = oldPos
            if (index > 0) out.append('\n')
            newStarts[index] = out.length
            val imageLine = line.length == 1 && line[0] == EPUB_IMAGE_PLACEHOLDER
            isImageLine[index] = imageLine
            if (!imageLine) out.append(EPUB_PARAGRAPH_INDENT)
            out.append(line)
            oldPos += line.length + 1
        }
        val indented = out.toString()

        fun mapOffset(offset: Int): Int {
            if (offset <= 0) return if (isImageLine.firstOrNull() == true) 0 else indentLength.coerceAtMost(indented.length)
            if (offset >= raw.length) return indented.length
            var low = 0
            var high = lines.size - 1
            var found = 0
            while (low <= high) {
                val mid = (low + high) ushr 1
                if (oldStarts[mid] <= offset) {
                    found = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
            val line = lines[found]
            val lineEnd = oldStarts[found] + line.length
            if (offset > lineEnd) {
                return if (found + 1 < lines.size) newStarts[found + 1] else indented.length
            }
            val prefix = if (isImageLine[found]) 0 else indentLength
            val inLine = (offset - oldStarts[found]).coerceIn(0, line.length)
            return newStarts[found] + prefix + inLine
        }

        val anchors = LinkedHashMap<String, Int>(extracted.anchors.size)
        for ((id, offset) in extracted.anchors) {
            anchors[id] = mapOffset(offset)
        }
        val images = extracted.images.map { ExtractedImage(offset = mapOffset(it.offset), entryName = it.entryName) }
        return ChapterContent(indented, anchors, images)
    }

    // ---------------- 目录 ----------------

    private data class RawTocEntry(val title: String, val href: String, val level: Int)

    private fun parseToc(zip: ZipFile, lookup: EntryLookup, pkg: PackageInfo, chapters: ChaptersResult): List<TocItem> {
        val spineIndexByEntry = HashMap<String, Int>()
        for ((index, item) in pkg.spine.withIndex()) {
            val entryName = lookup.find(item.entryPath) ?: continue
            spineIndexByEntry.putIfAbsent(entryName, index)
        }

        fun buildItems(rawEntries: List<RawTocEntry>, docEntry: String): List<TocItem> {
            val baseDir = EpubPaths.directoryOf(docEntry)
            val items = ArrayList<TocItem>(rawEntries.size)
            for (raw in rawEntries) {
                val title = collapseWhitespace(raw.title)
                if (title.isEmpty()) continue
                val href = raw.href.trim()
                if (href.isEmpty()) continue
                val target = EpubPaths.resolve(baseDir, href) ?: continue
                val targetEntry = if (target.path.isEmpty()) docEntry else (lookup.find(target.path) ?: continue)
                val spineIndex = spineIndexByEntry[targetEntry] ?: continue
                val chapterStart = chapters.spineStarts[spineIndex]
                val anchor = target.fragment?.let { chapters.spineAnchors[spineIndex][it] }
                val offset = if (anchor != null) chapterStart + anchor else chapterStart
                items.add(TocItem(offset = offset, title = title, ordinal = 0, level = raw.level))
            }
            if (items.isEmpty()) return emptyList()
            val minLevel = items.minOf { it.level }
            return items.mapIndexed { index, item ->
                item.copy(ordinal = index, level = item.level - minLevel)
            }
        }

        val navItem = pkg.navItem
        if (navItem != null) {
            val navEntry = lookup.find(navItem.entryPath)
            if (navEntry != null) {
                val raw = parseNavEntries(zip, navEntry)
                if (raw.isNotEmpty()) {
                    val items = buildItems(raw, navEntry)
                    if (items.isNotEmpty()) return items
                }
            }
        }
        val ncxItem = pkg.ncxItem
        if (ncxItem != null) {
            val ncxEntry = lookup.find(ncxItem.entryPath)
            if (ncxEntry != null) {
                val raw = parseNcxEntries(zip, ncxEntry)
                if (raw.isNotEmpty()) return buildItems(raw, ncxEntry)
            }
        }
        return emptyList()
    }

    private fun parseNavEntries(zip: ZipFile, entryName: String): List<RawTocEntry> {
        val bytes = readEntryBytes(zip, entryName) ?: return emptyList()
        val text = replaceNamedEntities(decodeText(bytes))
        val doc = runCatching { parseXmlText(text, "nav") }.getOrNull() ?: return emptyList()
        return parseNavDocument(doc)
    }

    private fun parseNavDocument(doc: Document): List<RawTocEntry> {
        val root = doc.documentElement ?: return emptyList()
        val navs = ArrayList<Element>()
        if (elementName(root) == "nav") navs.add(root)
        navs.addAll(descendants(root, "nav"))
        if (navs.isEmpty()) return emptyList()
        var tocNav: Element? = null
        for (nav in navs) {
            val type = epubType(nav)
            if (type.split(TOKEN_SPLIT_REGEX).any { it.equals("toc", ignoreCase = true) }) {
                tocNav = nav
                break
            }
        }
        if (tocNav == null) {
            tocNav = navs.firstOrNull { directChildElements(it, "ol").isNotEmpty() || firstDescendant(it, "ol") != null }
        }
        val nav = tocNav ?: return emptyList()
        val rootOl = directChildElements(nav, "ol").firstOrNull() ?: firstDescendant(nav, "ol") ?: return emptyList()
        val result = ArrayList<RawTocEntry>()
        parseNavOl(rootOl, 0, result)
        return result
    }

    private fun parseNavOl(ol: Element, depth: Int, out: MutableList<RawTocEntry>) {
        for (li in directChildElements(ol, "li")) {
            val children = directChildElements(li)
            var label: Element? = null
            var nested: Element? = null
            for (child in children) {
                when (elementName(child)) {
                    "a", "span" -> if (label == null) label = child
                    "ol" -> if (nested == null) nested = child
                }
            }
            if (nested == null) nested = firstDescendant(li, "ol")
            if (label != null) {
                val title = label.textContent.orEmpty()
                val href = if (elementName(label) == "a") attr(label, "href") else ""
                if (title.isNotBlank() && href.isNotBlank()) {
                    out.add(RawTocEntry(title = title, href = href, level = depth))
                }
            }
            if (nested != null) parseNavOl(nested, depth + 1, out)
        }
    }

    private fun parseNcxEntries(zip: ZipFile, entryName: String): List<RawTocEntry> {
        val bytes = readEntryBytes(zip, entryName) ?: return emptyList()
        val text = replaceNamedEntities(decodeText(bytes))
        val doc = runCatching { parseXmlText(text, "toc.ncx") }.getOrNull() ?: return emptyList()
        return parseNcxDocument(doc)
    }

    private fun parseNcxDocument(doc: Document): List<RawTocEntry> {
        val root = doc.documentElement ?: return emptyList()
        val navMap = if (elementName(root) == "navmap") root else firstDescendant(root, "navmap") ?: return emptyList()
        val out = ArrayList<RawTocEntry>()
        parseNavPoints(navMap, 0, out)
        return out
    }

    private fun parseNavPoints(parent: Element, depth: Int, out: MutableList<RawTocEntry>) {
        for (point in directChildElements(parent, "navpoint")) {
            val label = directChildElements(point, "navlabel").firstOrNull()
            val textElement = label?.let { directChildElements(it, "text").firstOrNull() ?: firstDescendant(it, "text") }
            val title = textElement?.textContent.orEmpty()
            val content = directChildElements(point, "content").firstOrNull()
            val src = content?.let { attr(it, "src") }.orEmpty()
            if (title.isNotBlank() && src.isNotBlank()) {
                out.add(RawTocEntry(title = title, href = src, level = depth))
            }
            parseNavPoints(point, depth + 1, out)
        }
    }

    private fun epubType(element: Element): String {
        val attrs = element.attributes
        if (attrs != null) {
            for (index in 0 until attrs.length) {
                val attribute = attrs.item(index)
                val nodeName = attribute.nodeName.lowercase(Locale.ROOT)
                val local = (attribute.localName ?: attribute.nodeName.substringAfter(':')).lowercase(Locale.ROOT)
                if (local == "type" && (nodeName.startsWith("epub:") || attribute.namespaceURI == EPUB_OPS_NS)) {
                    return attribute.nodeValue.orEmpty()
                }
            }
        }
        return attr(element, "epub:type")
    }

    // ---------------- XML / 文本工具 ----------------

    private fun newDocumentBuilder(): DocumentBuilder {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        runCatching { factory.isXIncludeAware = false }
        runCatching { factory.isExpandEntityReferences = false }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        builder.setErrorHandler(object : ErrorHandler {
            override fun warning(exception: SAXParseException) = Unit
            override fun error(exception: SAXParseException) {
                throw exception
            }

            override fun fatalError(exception: SAXParseException) {
                throw exception
            }
        })
        return builder
    }

    private fun parseXmlBytes(bytes: ByteArray, what: String): Document {
        try {
            return newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        } catch (_: Exception) {
            // 某些 EPUB 在 OPF/container 里用了 &nbsp; 等 HTML 命名实体；把已知实体换成数字引用后再试一次。
            return try {
                newDocumentBuilder().parse(InputSource(StringReader(replaceNamedEntities(decodeText(bytes)))))
            } catch (_: Exception) {
                throw EpubFormatException("$what 解析失败")
            }
        }
    }

    private fun parseXmlText(text: String, what: String): Document {
        return try {
            newDocumentBuilder().parse(InputSource(StringReader(text)))
        } catch (_: Exception) {
            throw EpubFormatException("$what 解析失败")
        }
    }

    private fun replaceNamedEntities(text: String): String {
        if ('&' !in text) return text
        return ENTITY_NAME_REGEX.replace(text) { match ->
            val name = match.groupValues[1]
            val mapped = HtmlTextExtractor.namedEntity(name)
            if (mapped != null && mapped.codePointCount(0, mapped.length) == 1) {
                "&#${mapped.codePointAt(0)};"
            } else {
                match.value
            }
        }
    }

    private fun decodeText(bytes: ByteArray): String {
        val charset = when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        var text = String(bytes, charset)
        if (text.startsWith("\uFEFF")) text = text.substring(1)
        return text
    }

    private fun requireEntryBytes(zip: ZipFile, lookup: EntryLookup, path: String, what: String): ByteArray {
        val entryName = lookup.find(path) ?: throw EpubFormatException("EPUB 缺少 $what")
        return readEntryBytes(zip, entryName) ?: throw EpubFormatException("EPUB 无法读取 $what")
    }

    private fun readEntryBytes(zip: ZipFile, entryName: String): ByteArray? {
        val entry = zip.getEntry(entryName) ?: return null
        return try {
            zip.getInputStream(entry).use { it.readBytes() }
        } catch (_: Exception) {
            null
        }
    }

    private fun collapseWhitespace(raw: String): String = WHITESPACE_REGEX.replace(raw, " ").trim()

    private fun extensionOf(path: String): String {
        val name = path.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        return if (dot < 0 || dot == name.length - 1) "" else name.substring(dot + 1).lowercase(Locale.ROOT)
    }

    private fun elementName(element: Element): String =
        (element.localName ?: element.nodeName.substringAfter(':')).lowercase(Locale.ROOT)

    private fun attr(element: Element, name: String): String {
        if (element.hasAttribute(name)) return element.getAttribute(name)
        val attrs = element.attributes ?: return ""
        for (index in 0 until attrs.length) {
            val attribute = attrs.item(index)
            if (attribute.nodeName.equals(name, ignoreCase = true)) return attribute.nodeValue.orEmpty()
            val local = attribute.localName ?: attribute.nodeName.substringAfter(':')
            if (local.equals(name, ignoreCase = true)) return attribute.nodeValue.orEmpty()
        }
        return ""
    }

    private fun directChildElements(parent: Element, name: String? = null): List<Element> {
        val result = ArrayList<Element>()
        var node = parent.firstChild
        while (node != null) {
            if (node is Element) {
                if (name == null || elementName(node) == name) result.add(node)
            }
            node = node.nextSibling
        }
        return result
    }

    private fun descendants(element: Element, name: String, out: MutableList<Element> = ArrayList()): List<Element> {
        var node = element.firstChild
        while (node != null) {
            if (node is Element) {
                if (elementName(node) == name) out.add(node)
                descendants(node, name, out)
            }
            node = node.nextSibling
        }
        return out
    }

    private fun firstDescendant(element: Element, name: String): Element? = descendants(element, name).firstOrNull()
}
