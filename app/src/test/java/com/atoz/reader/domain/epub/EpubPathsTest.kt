package com.atoz.reader.domain.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpubPathsTest {

    @Test
    fun directoryOfReturnsParentOrEmpty() {
        assertEquals("OEBPS", EpubPaths.directoryOf("OEBPS/content.opf"))
        assertEquals("OEBPS/Text", EpubPaths.directoryOf("OEBPS/Text/ch1.xhtml"))
        assertEquals("", EpubPaths.directoryOf("content.opf"))
        assertEquals("", EpubPaths.directoryOf("/content.opf"))
    }

    @Test
    fun resolvesRelativeDotAndParentSegments() {
        val up = EpubPaths.resolve("OEBPS/Text", "../Images/a.png")!!
        assertEquals("OEBPS/Images/a.png", up.path)
        assertNull(up.fragment)

        val dot = EpubPaths.resolve("", "./META-INF/../OEBPS/content.opf")!!
        assertEquals("OEBPS/content.opf", dot.path)

        val sameDir = EpubPaths.resolve("OEBPS", "Text/ch1.xhtml")!!
        assertEquals("OEBPS/Text/ch1.xhtml", sameDir.path)

        assertNull(EpubPaths.resolve("OEBPS", "../../../evil.txt"))
    }

    @Test
    fun decodesPercentEncodingAndStripsFragment() {
        val href = EpubPaths.resolve("OEBPS", "Text/%E4%B8%AD%E6%96%87%20%E7%AB%A0.xhtml#%E5%B0%8F%E8%8A%82")!!
        assertEquals("OEBPS/Text/中文 章.xhtml", href.path)
        assertEquals("小节", href.fragment)

        val plus = EpubPaths.resolve("", "a+b.txt")!!
        assertEquals("a+b.txt", plus.path)
    }

    @Test
    fun splitsFragmentAndHandlesPureFragment() {
        assertEquals("a.xhtml" to "id1", EpubPaths.splitFragment("a.xhtml#id1"))
        assertEquals("a.xhtml" to null, EpubPaths.splitFragment("a.xhtml"))
        val pure = EpubPaths.resolve("OEBPS/Text", "#id2")!!
        assertEquals("", pure.path)
        assertEquals("id2", pure.fragment)
    }

    @Test
    fun entryLookupFallsBackToCaseInsensitiveMatch() {
        val lookup = EntryLookup(listOf("OEBPS/Text/Chapter1.xhtml", "OEBPS/Images/COVER.JPG"))
        assertEquals("OEBPS/Text/Chapter1.xhtml", lookup.find("OEBPS/Text/chapter1.xhtml"))
        assertEquals("OEBPS/Images/COVER.JPG", lookup.find("/oebps/images/cover.jpg"))
        assertNull(lookup.find("OEBPS/Text/missing.xhtml"))
    }
}
