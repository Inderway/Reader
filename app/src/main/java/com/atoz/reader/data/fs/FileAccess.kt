package com.atoz.reader.data.fs

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import com.atoz.reader.domain.shelf.ParentFolderNaming
import java.io.File

object FileAccess {
    const val DEFAULT_DIR = "/storage/emulated/0"
    private const val TXT_EXTENSION = "txt"
    private const val EPUB_EXTENSION = "epub"

    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    /** 优先跳转到本应用的“所有文件访问”开关页，部分 ROM 没有该页时退到总列表。 */
    fun openAllFilesAccessSettings(context: Context): Boolean {
        val packageUri = Uri.parse("package:${context.packageName}")
        val specific = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri)
        val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        val candidates = listOf(specific, fallback)
        for (intent in candidates) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // 尝试下一个候选页。
            } catch (_: SecurityException) {
                // 同上。
            }
        }
        return false
    }

    fun normalizePath(path: String): String =
        runCatching { File(path).canonicalPath }.getOrDefault(File(path).absolutePath)

    /** 本地导入时用于书架归类的父文件夹名；取不到外部存储根目录时按空集合兜底。 */
    fun shelfParentFolderName(path: String): String? {
        val storageRoots = runCatching { setOf(Environment.getExternalStorageDirectory().path) }
            .getOrDefault(emptySet())
        return ParentFolderNaming.shelfFolderNameFor(path, storageRoots)
    }

    fun isTxtFile(file: File): Boolean =
        file.isFile && file.extension.equals(TXT_EXTENSION, ignoreCase = true)

    fun isEpubFile(file: File): Boolean =
        file.isFile && file.extension.equals(EPUB_EXTENSION, ignoreCase = true)

    fun isBookFile(file: File): Boolean = isTxtFile(file) || isEpubFile(file)

    fun titleFromFile(file: File): String =
        file.nameWithoutExtension.ifBlank { file.name }.trim()

    fun isReadableFile(file: File): Boolean = file.isFile && file.canRead()

    fun isReadableDirectory(file: File): Boolean = file.isDirectory && file.canRead()

    fun resolveInitialDirectory(preferred: String?): File {
        val candidates = listOfNotNull(preferred, DEFAULT_DIR, "/")
        return candidates
            .asSequence()
            .map(::File)
            .firstOrNull(::isReadableDirectory)
            ?: File("/")
    }

    /** 目录不可读时返回 null，调用方据此提示错误而不是展示成空目录。 */
    fun listDirectory(dir: File): DirListing? {
        val children = dir.listFiles() ?: return null
        val directories = children
            .filter { it.isDirectory }
            .sortedBy { it.name.lowercase() }
        val bookFiles = children
            .filter { isBookFile(it) }
            .sortedBy { it.name.lowercase() }
        return DirListing(directories, bookFiles)
    }

    fun breadcrumbs(path: String): List<Breadcrumb> {
        val segments = path.split(File.separatorChar).filter { it.isNotEmpty() }
        if (segments.isEmpty()) return listOf(Breadcrumb("/", "/"))
        val crumbs = mutableListOf(Breadcrumb("/", "/"))
        var accumulated = ""
        for (segment in segments) {
            accumulated += "/$segment"
            crumbs += Breadcrumb(segment, accumulated)
        }
        return crumbs
    }
}

data class DirListing(
    val directories: List<File>,
    /** 目录下的图书文件（.txt 与 .epub）。 */
    val bookFiles: List<File>,
)

data class Breadcrumb(
    val name: String,
    val path: String,
)
