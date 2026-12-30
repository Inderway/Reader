package com.atoz.reader.domain.text

interface TextSource {
    val length: Int
    fun subSequence(startIndex: Int, endIndex: Int): CharSequence
}

class MemoryTextSource(private val text: String) : TextSource {
    override val length: Int get() = text.length

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        text.subSequence(startIndex, endIndex)
}
