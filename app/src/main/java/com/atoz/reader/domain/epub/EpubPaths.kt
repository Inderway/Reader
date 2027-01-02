package com.atoz.reader.domain.epub

import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * EPUB 内路径工具：OPF/章节相对路径解析（处理 ./、../、百分号编码、去掉 #fragment），
 * 以及大小写不敏感的 zip 条目查找兜底。纯 Kotlin/JDK，可在 JVM 单测运行。
 */
object EpubPaths {

    data class Href(val path: String, val fragment: String?)

    /** 目录部分：'OEBPS/content.opf' → 'OEBPS'；根目录返回 ""。 */
    fun directoryOf(entryName: String): String {
        val normalized = entryName.replace('\\', '/').trimStart('/')
        val slash = normalized.lastIndexOf('/')
        return if (slash < 0) "" else normalized.substring(0, slash)
    }

    /** 拆分 href 里的 #fragment（不在这里做百分号解码）。 */
    fun splitFragment(href: String): Pair<String, String?> {
        val hash = href.indexOf('#')
        return if (hash < 0) href to null else href.substring(0, hash) to href.substring(hash + 1)
    }

    /**
     * 把 href 解析为相对 baseDir 的 zip 内条目路径（已百分号解码、规范化 ./ 与 ../）。
     * 越出 zip 根目录返回 null；纯 fragment（path 为空）仍返回路径为空、fragment 非空的 Href，由调用方按当前文档处理。
     */
    fun resolve(baseDir: String, href: String): Href? {
        val (rawPath, rawFragment) = splitFragment(href.trim())
        val withoutQuery = rawPath.substringBefore('?')
        val decodedPath = percentDecode(withoutQuery).replace('\\', '/')
        val fragment = rawFragment?.let { percentDecode(it) }
        if (decodedPath.isEmpty()) {
            return if (fragment != null) Href("", fragment) else null
        }
        val base = baseDir.replace('\\', '/').trim('/')
        val combined = when {
            decodedPath.startsWith("/") -> decodedPath.trimStart('/')
            base.isEmpty() -> decodedPath
            else -> "$base/$decodedPath"
        }
        val normalized = normalizeSegments(combined) ?: return null
        return Href(normalized, fragment)
    }

    /** 规范化 zip 条目名（去掉前导 '/'、反斜杠转 '/'、折叠 ./ 与 ../；越界时保留尽力结果）。 */
    fun normalizeEntryName(path: String): String {
        val replaced = path.replace('\\', '/').trimStart('/')
        return normalizeSegments(replaced) ?: replaced
    }

    private fun normalizeSegments(path: String): String? {
        val parts = ArrayList<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.size - 1)
                else -> parts.add(segment)
            }
        }
        return parts.joinToString("/")
    }

    /** 百分号编码解码（按 UTF-8 字节解释连续 %XX；'+' 保持字面量，不当作空格）。 */
    fun percentDecode(value: String): String {
        if ('%' !in value) return value
        val out = StringBuilder(value.length)
        val bytes = ByteArrayOutputStream()
        var index = 0
        while (index < value.length) {
            val c = value[index]
            if (c == '%' && index + 2 < value.length && hex(value[index + 1]) >= 0 && hex(value[index + 2]) >= 0) {
                bytes.reset()
                while (index + 2 < value.length && value[index] == '%') {
                    val hi = hex(value[index + 1])
                    val lo = hex(value[index + 2])
                    if (hi < 0 || lo < 0) break
                    bytes.write((hi shl 4) or lo)
                    index += 3
                }
                out.append(String(bytes.toByteArray(), Charsets.UTF_8))
            } else {
                out.append(c)
                index++
            }
        }
        return out.toString()
    }

    private fun hex(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
}

/** zip 条目名索引：精确匹配优先，找不到时按小写形式兜底。 */
class EntryLookup(entryNames: Collection<String>) {
    private val exact: Set<String> = entryNames.toHashSet()
    private val lower = HashMap<String, String>(entryNames.size)

    init {
        for (name in entryNames) {
            lower.putIfAbsent(name.lowercase(Locale.ROOT), name)
        }
    }

    fun find(path: String): String? {
        val normalized = EpubPaths.normalizeEntryName(path)
        if (normalized in exact) return normalized
        return lower[normalized.lowercase(Locale.ROOT)]
    }
}
