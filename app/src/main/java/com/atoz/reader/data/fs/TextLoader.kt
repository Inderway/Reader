package com.atoz.reader.data.fs

import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.Charset

object TextLoader {
    private const val BUFFER_CHARS = 64 * 1024

    @Throws(IOException::class)
    fun load(file: File, charset: Charset): String {
        val builder = StringBuilder()
        val buffer = CharArray(BUFFER_CHARS)
        BufferedReader(InputStreamReader(FileInputStream(file), charset), BUFFER_CHARS).use { reader ->
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                builder.append(buffer, 0, count)
            }
        }
        // BOM 是编码标记而非正文，留在文本开头会占掉一个字符偏移并干扰目录匹配。
        if (builder.isNotEmpty() && builder[0] == '\uFEFF') {
            builder.deleteCharAt(0)
        }
        return builder.toString()
    }
}
