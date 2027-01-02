package com.atoz.reader.domain.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlTextExtractorTest {

    @Test
    fun blockTagsBreakLinesAndInlineTagsPassThrough() {
        val html = "<div><h2>标题</h2><p>第一段 <em>强调</em>文字</p><p>第二段</p></div>"
        val result = HtmlTextExtractor.extract(html)
        assertEquals("标题\n第一段 强调文字\n第二段", result.text)
    }

    @Test
    fun brProducesNewlineBothForms() {
        val html = "<p>第一行<br/>第二行<br>第三行</p>"
        assertEquals("第一行\n第二行\n第三行", HtmlTextExtractor.extract(html).text)
    }

    @Test
    fun stripsHeadScriptAndStyleContent() {
        val html = """
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml">
            <head><title>不应出现</title><style>p { color: red; }</style></head>
            <body>
            <p>正文</p>
            <script type="text/javascript">if (a < b) { alert("x"); }</script>
            <p>后文</p>
            </body></html>
        """.trimIndent()
        assertEquals("正文\n后文", HtmlTextExtractor.extract(html).text)
    }

    @Test
    fun skipsCommentsCdataAndDoctype() {
        val html = """<?xml version="1.0"?><!DOCTYPE html PUBLIC "x" "y"><p>甲<!-- 注释 -->乙</p><![CDATA[<p>丢弃</p>]]><p>丙</p>"""
        assertEquals("甲乙\n丙", HtmlTextExtractor.extract(html).text)
    }

    @Test
    fun decodesNamedAndNumericEntities() {
        val html = "<p>&#20013;&#x6587; &amp; &lt;&gt; &quot;&apos; &mdash;&hellip;&#x1F600; &unknown;</p>"
        assertEquals("中文 & <> \"' —…😀 &unknown;", HtmlTextExtractor.extract(html).text)
    }

    @Test
    fun knownNamedEntitiesDecodeToCharacters() {
        val html = "<p>a&nbsp;b &mdash; &ndash; &ldquo;引&rdquo; &lsquo;号&rsquo; &middot; &copy; &reg; &trade; &times; &laquo;x&raquo; &bull; &deg; &euro; &pound; &yen; &cent; &sect; &para; &plusmn; &frac12; &sup2; &sup3; &micro;</p>"
        val text = HtmlTextExtractor.extract(html).text
        assertEquals(
            "a\u00A0b — – “引” ‘号’ · © ® ™ × «x» • ° € £ ¥ ¢ § ¶ ± ½ ² ³ µ",
            text,
        )
    }

    @Test
    fun collapsesWhitespaceAndTrimsFullWidthAndNbsp() {
        val html = "<p>　a   b\t\tc\n d\u00A0</p><p>&nbsp;</p><p>\u3000</p><p>　第二段　</p>"
        assertEquals("a b c d\n第二段", HtmlTextExtractor.extract(html).text)
    }

    @Test
    fun malformedHtmlDoesNotCrashOrLoop() {
        val cases = listOf(
            "<p>ok</p><",
            "<p>a < b</p>",
            "<p title=\"a > b\">文字</p>",
            "<p>前<span class='x'>后</span><br/>行",
            "<p>截断<script>alert(1)<p>不应出现</p>",
            "<img src=\"x.png",
            "<p>甲<br><br><br>乙</p>",
            "<><><p>怪</p><//>",
        )
        for (html in cases) {
            val result = HtmlTextExtractor.extract(html)
            // 只要求正常返回、不挂起；具体输出至少包含可读文本或安全为空。
            assertTrue(result.text.length < html.length + 16)
        }
        assertEquals("ok", HtmlTextExtractor.extract("<p>ok</p><").text)
        assertEquals("文字", HtmlTextExtractor.extract("<p title=\"a > b\">文字</p>").text)
        assertEquals("a < b", HtmlTextExtractor.extract("<p>a < b</p>").text)
    }

    @Test
    fun imageTagsBecomePlaceholderLinesAndRecordOffsets() {
        val html = """
            <div>
            <p id="p1">第一段</p>
            <p>前文<img src="img/pic.png" alt="x"/>后文</p>
            <img src="missing.png"/>
            <svg><image xlink:href="pic2.jpg"/></svg>
            <p id="p2"><a name="n2"></a>第二段</p>
            </div>
        """.trimIndent()
        val resolved = mapOf(
            "img/pic.png" to "OEBPS/Images/pic.png",
            "pic2.jpg" to "OEBPS/Images/pic2.jpg",
        )
        val result = HtmlTextExtractor.extract(html) { src -> resolved[src] }
        val expected = "第一段\n前文\n\uFFFC\n后文\n\uFFFC\n第二段"
        assertEquals(expected, result.text)

        val firstPlaceholder = expected.indexOf('\uFFFC')
        val secondPlaceholder = expected.lastIndexOf('\uFFFC')
        assertEquals(
            listOf(
                ExtractedImage(firstPlaceholder, "OEBPS/Images/pic.png"),
                ExtractedImage(secondPlaceholder, "OEBPS/Images/pic2.jpg"),
            ),
            result.images,
        )
        assertEquals(0, result.anchors["p1"])
        assertEquals(expected.indexOf("第二段"), result.anchors["p2"])
        assertEquals(expected.indexOf("第二段"), result.anchors["n2"])
    }

    @Test
    fun anchorOffsetAdjustsAfterTrimming() {
        val result = HtmlTextExtractor.extract("<p>   <span id=\"s\">甲乙</span></p><p id=\"t\">丙</p>")
        assertEquals("甲乙\n丙", result.text)
        assertEquals(0, result.anchors["s"])
        assertEquals(3, result.anchors["t"])
    }

    @Test
    fun rubyRtAndRpDiscardPronunciation() {
        val html = "<p><ruby>漢<rt>かん</rt><rp>（かん）</rp></ruby>字</p>"
        assertEquals("漢字", HtmlTextExtractor.extract(html).text)
    }

    @Test
    fun tableCellsAndListsProduceSeparateLines() {
        val html = "<ul><li>一</li><li>二</li></ul><table><tr><td>甲</td><td>乙</td></tr></table>"
        assertEquals("一\n二\n甲\n乙", HtmlTextExtractor.extract(html).text)
    }
}
