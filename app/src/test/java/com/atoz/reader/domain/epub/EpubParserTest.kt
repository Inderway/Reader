package com.atoz.reader.domain.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class EpubParserTest {

    private fun text(entry: String, content: String): Pair<String, ByteArray> =
        entry to content.trimIndent().toByteArray(Charsets.UTF_8)

    private fun writeZip(dir: File, name: String, entries: List<Pair<String, ByteArray>>): File {
        val file = File(dir, name)
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            for ((entryName, bytes) in entries) {
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun expectFormatException(block: () -> Unit) {
        try {
            block()
            fail("应抛出 EpubFormatException")
        } catch (_: EpubFormatException) {
            // 预期
        }
    }

    private fun navEpubEntries(extra: List<Pair<String, ByteArray>> = emptyList()): List<Pair<String, ByteArray>> {
        val container = text(
            "META-INF/container.xml",
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>
            """,
        )
        val opf = text(
            "OEBPS/content.opf",
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>  测试 书 &amp; 标题 </dc:title>
              </metadata>
              <manifest>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                <item id="c1" href="Text/ch1.xhtml" media-type="application/xhtml+xml"/>
                <item id="c2" href="Text/ch2.xhtml" media-type="application/xhtml+xml"/>
                <item id="img" href="Images/pic.png" media-type="image/png"/>
                <item id="cover" href="Images/cover.jpg" media-type="image/jpeg" properties="cover-image"/>
              </manifest>
              <spine>
                <itemref idref="c1"/>
                <itemref idref="c2"/>
              </spine>
            </package>
            """,
        )
        val ch1 = text(
            "OEBPS/Text/ch1.xhtml",
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml">
            <head><title>不应出现</title><style>p { color: red; }</style></head>
            <body>
              <h1 id="ch1">第一章 开始</h1>
              <p>第一段&lt;内容&gt;。</p>
              <p>看到图片<img src="../Images/pic.png" alt="图"/>之后。</p>
              <p id="sec1"><a name="anchor1"></a>小节 正文</p>
            </body>
            </html>
            """,
        )
        val ch2 = text(
            "OEBPS/Text/ch2.xhtml",
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml">
            <head><title>Chapter 2</title></head>
            <body>
              <h2 id="ch2">第二章</h2>
              <p>第二段。</p>
            </body>
            </html>
            """,
        )
        val nav = text(
            "OEBPS/nav.xhtml",
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
            <body>
              <nav epub:type="toc">
                <ol>
                  <li><a href="Text/ch1.xhtml"> 第一章 </a>
                    <ol>
                      <li><a href="Text/ch1.xhtml#sec1">小节　一</a></li>
                      <li><a href="Text/ch1.xhtml#anchor1">命名锚点</a></li>
                      <li><a href="Text/ch1.xhtml#missing">无锚点</a></li>
                    </ol>
                  </li>
                  <li><a href="Text/ch2.xhtml#ch2">第二章</a></li>
                  <li><a href="Text/ch2.xhtml#missing">章节内无锚点</a></li>
                  <li><a href="Other/notspine.xhtml">非 spine</a></li>
                </ol>
              </nav>
            </body>
            </html>
            """,
        )
        return listOf(
            text("mimetype", "application/epub+zip"),
            container,
            opf,
            ch1,
            ch2,
            nav,
            "OEBPS/Images/pic.png" to byteArrayOf(1, 2, 3),
            "OEBPS/Images/cover.jpg" to byteArrayOf(4, 5, 6),
        ) + extra
    }

    @Test
    fun parsesNavEpubWithTextTocImagesAndMetadata() {
        val dir = Files.createTempDirectory("reader-epub-nav").toFile()
        try {
            val file = writeZip(dir, "book.epub", navEpubEntries())
            ZipFile(file).use { zip ->
                val doc = EpubParser.parse(zip)
                val expectedText = listOf(
                    "　　第一章 开始",
                    "　　第一段<内容>。",
                    "　　看到图片",
                    "\uFFFC",
                    "　　之后。",
                    "　　小节 正文",
                    "　　第二章",
                    "　　第二段。",
                ).joinToString("\n")
                assertEquals(expectedText, doc.text)
                assertEquals("测试 书 & 标题", doc.title)
                assertEquals("OEBPS/Images/cover.jpg", doc.coverEntry)
                assertTrue(doc.text.indexOf("第一章") < doc.text.indexOf("第二章"))
                assertTrue("head/style 不应进入正文", "不应出现" !in doc.text && "color" !in doc.text)

                assertEquals(1, doc.images.size)
                assertEquals(EpubImageRef(doc.text.indexOf('\uFFFC'), "OEBPS/Images/pic.png"), doc.images.single())
                assertEquals(doc.text.indexOf('\uFFFC'), doc.images.single().offset)

                val expectedTitles = listOf("第一章", "小节 一", "命名锚点", "无锚点", "第二章", "章节内无锚点")
                assertEquals(expectedTitles, doc.toc.map { it.title })
                assertEquals(listOf(0, 1, 1, 1, 0, 0), doc.toc.map { it.level })
                assertEquals(listOf(0, 1, 2, 3, 4, 5), doc.toc.map { it.ordinal })

                val chapter1Start = 0
                val chapter2Start = doc.text.indexOf("　　第二章")
                // 无 fragment 的条目指向章节起点；有 fragment 的条目指向锚点（找不到时退回章节起点）。
                assertEquals(chapter1Start, doc.toc[0].offset)
                assertEquals(doc.text.indexOf("小节 正文"), doc.toc[1].offset)
                assertEquals(doc.text.indexOf("小节 正文"), doc.toc[2].offset)
                assertEquals(chapter1Start, doc.toc[3].offset)
                assertEquals(doc.text.indexOf("第二章"), doc.toc[4].offset)
                assertEquals(chapter2Start, doc.toc[5].offset)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun readTitleAndCoverEntryWithoutFullParse() {
        val dir = Files.createTempDirectory("reader-epub-meta").toFile()
        try {
            val file = writeZip(dir, "book.epub", navEpubEntries())
            ZipFile(file).use { zip ->
                assertEquals("测试 书 & 标题", EpubParser.readTitle(zip))
                assertEquals("OEBPS/Images/cover.jpg", EpubParser.readCoverEntry(zip))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun parsesEpub2WithNcxAndMetaCover() {
        val dir = Files.createTempDirectory("reader-epub-ncx").toFile()
        try {
            val entries = listOf(
                text(
                    "META-INF/container.xml",
                    """
                    <?xml version="1.0"?>
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles><rootfile full-path="OPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles>
                    </container>
                    """,
                ),
                text(
                    "OPS/book.opf",
                    """
                    <?xml version="1.0"?>
                    <package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="uid">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:title>旧书</dc:title>
                        <meta name="cover" content="cov"/>
                      </metadata>
                      <manifest>
                        <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                        <item id="c1" href="Text/ch1.html" media-type="application/xhtml+xml"/>
                        <item id="c2" href="Text/ch2.html" media-type="application/xhtml+xml"/>
                        <item id="cov" href="Images/cover.png" media-type="image/png"/>
                      </manifest>
                      <spine toc="ncx"><itemref idref="c1"/><itemref idref="c2"/></spine>
                    </package>
                    """,
                ),
                text("OPS/Text/ch1.html", "<html><body><h1 id=\"a1\">第一章</h1><p id=\"a2\">内容一</p></body></html>"),
                text("OPS/Text/ch2.html", "<html><body><p>内容二</p></body></html>"),
                text(
                    "OPS/toc.ncx",
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
                      <head><meta name="dtb:uid" content="uid"/></head>
                      <docTitle><text>旧书</text></docTitle>
                      <navMap>
                        <navPoint id="n1" playOrder="1">
                          <navLabel><text>  第一章  </text></navLabel>
                          <content src="Text/ch1.html#a1"/>
                          <navPoint id="n1-1" playOrder="2">
                            <navLabel><text>子节</text></navLabel>
                            <content src="Text/ch1.html#a2"/>
                          </navPoint>
                        </navPoint>
                        <navPoint id="n2" playOrder="3">
                          <navLabel><text>第二章</text></navLabel>
                          <content src="Text/ch2.html#missing"/>
                        </navPoint>
                      </navMap>
                    </ncx>
                    """,
                ),
                "OPS/Images/cover.png" to byteArrayOf(9, 9),
            )
            val file = writeZip(dir, "old.epub", entries)
            ZipFile(file).use { zip ->
                val doc = EpubParser.parse(zip)
                assertEquals(listOf("　　第一章", "　　内容一", "　　内容二").joinToString("\n"), doc.text)
                assertEquals("旧书", doc.title)
                assertEquals("OPS/Images/cover.png", doc.coverEntry)
                assertTrue(doc.images.isEmpty())
                assertEquals(listOf("第一章", "子节", "第二章"), doc.toc.map { it.title })
                assertEquals(listOf(0, 1, 0), doc.toc.map { it.level })
                assertEquals(doc.text.indexOf("第一章"), doc.toc[0].offset)
                assertEquals(doc.text.indexOf("内容一"), doc.toc[1].offset)
                assertEquals(doc.text.indexOf("　　内容二"), doc.toc[2].offset)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun reportsInvalidInputsAsFormatException() {
        val dir = Files.createTempDirectory("reader-epub-bad").toFile()
        try {
            val notZip = File(dir, "bad.epub").apply { writeText("not a zip") }
            expectFormatException { EpubParser.parse(notZip) }

            val missingContainer = writeZip(dir, "no-container.epub", listOf(text("mimetype", "application/epub+zip")))
            expectFormatException { ZipFile(missingContainer).use { EpubParser.parse(it) } }

            val missingOpf = writeZip(
                dir,
                "no-opf.epub",
                listOf(
                    text(
                        "META-INF/container.xml",
                        """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
                    ),
                ),
            )
            expectFormatException { ZipFile(missingOpf).use { EpubParser.parse(it) } }

            val malformedOpf = writeZip(
                dir,
                "bad-opf.epub",
                listOf(
                    text(
                        "META-INF/container.xml",
                        """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
                    ),
                    text("OEBPS/content.opf", "<package><metadata></package>"),
                ),
            )
            expectFormatException { ZipFile(malformedOpf).use { EpubParser.parse(it) } }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsDrmEncryptedContentButAllowsFontObfuscation() {
        val dir = Files.createTempDirectory("reader-epub-drm").toFile()
        try {
            val drmEncryption = text(
                "META-INF/encryption.xml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container" xmlns:enc="http://www.w3.org/2001/04/xmlenc#">
                  <enc:EncryptedData>
                    <enc:EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/>
                    <enc:CipherData><enc:CipherReference URI="OEBPS/Text/ch1.xhtml"/></enc:CipherData>
                  </enc:EncryptedData>
                </encryption>
                """,
            )
            val drmFile = writeZip(dir, "drm.epub", navEpubEntries(listOf(drmEncryption)))
            expectFormatException { ZipFile(drmFile).use { EpubParser.parse(it) } }

            val fontEncryption = text(
                "META-INF/encryption.xml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container" xmlns:enc="http://www.w3.org/2001/04/xmlenc#">
                  <enc:EncryptedData>
                    <enc:EncryptionMethod Algorithm="http://www.idpf.org/2008/embedding"/>
                    <enc:CipherData><enc:CipherReference URI="OEBPS/Fonts/f.ttf"/></enc:CipherData>
                  </enc:EncryptedData>
                </encryption>
                """,
            )
            val fontFile = writeZip(
                dir,
                "font-obf.epub",
                navEpubEntries(
                    listOf(
                        fontEncryption,
                        "OEBPS/Fonts/f.ttf" to byteArrayOf(0, 1, 2),
                    ),
                ),
            )
            ZipFile(fontFile).use { zip ->
                val doc = EpubParser.parse(zip)
                assertTrue(doc.text.isNotEmpty())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun decodesUtf16ChapterWithBomAndTitleFallsBackToNullWhenMissing() {
        val dir = Files.createTempDirectory("reader-epub-utf16").toFile()
        try {
            val opf = text(
                "OEBPS/content.opf",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>   </dc:title></metadata>
                  <manifest>
                    <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="c2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine><itemref idref="c1"/><itemref idref="c2"/></spine>
                </package>
                """,
            )
            val utf16Chapter = ("\uFEFF" + "<html><body><p>十六位编码</p></body></html>").toByteArray(Charsets.UTF_16LE)
            val entries = listOf(
                text(
                    "META-INF/container.xml",
                    """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
                ),
                opf,
                "OEBPS/ch1.xhtml" to utf16Chapter,
                text("OEBPS/ch2.xhtml", "<html><body><p>第二段</p></body></html>"),
            )
            val file = writeZip(dir, "utf16.epub", entries)
            ZipFile(file).use { zip ->
                val doc = EpubParser.parse(zip)
                assertEquals("　　十六位编码\n　　第二段", doc.text)
                assertNull(doc.title)
                assertNull(doc.coverEntry)
                assertTrue(doc.toc.isEmpty())
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
