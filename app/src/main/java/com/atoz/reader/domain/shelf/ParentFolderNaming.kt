package com.atoz.reader.domain.shelf

/**
 * 本地导入时的父文件夹归类规则（纯 Kotlin，不依赖 Android API）。
 * 书架文件夹只有一层：取文件直接父目录名；父目录是卷根目录或文件系统根目录时返回 null。
 */
object ParentFolderNaming {
    /**
     * 返回该文件路径用于书架归类的父文件夹名；父目录是卷根目录/文件系统根目录或取不到名字时返回 null。
     * 路径按 '/' 处理（Android 绝对路径）；storageRoots 为额外传入的存储根目录，比较前去掉首尾 '/'。
     */
    fun shelfFolderNameFor(path: String, storageRoots: Set<String> = emptySet()): String? {
        if (!path.startsWith("/")) return null
        val segments = path.split('/').filter { it.isNotEmpty() }
        val parentSegments = segments.dropLast(1)
        if (parentSegments.isEmpty()) return null
        // 卷根目录：只含一段（/sdcard、/data）、/storage/<X>、/storage/emulated/<N> 以及调用方传入的存储根目录。
        if (parentSegments.size == 1) return null
        if (parentSegments.size == 2 && parentSegments[0] == "storage") return null
        if (parentSegments.size == 3 && parentSegments[0] == "storage" && parentSegments[1] == "emulated") return null
        val parent = parentSegments.joinToString("/")
        val normalizedRoots = storageRoots.map { it.trim('/') }.filter { it.isNotEmpty() }.toSet()
        if (parent in normalizedRoots) return null
        return parentSegments.last().takeIf { it.isNotBlank() }
    }
}
