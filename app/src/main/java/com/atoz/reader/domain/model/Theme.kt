package com.atoz.reader.domain.model

// 领域层不依赖 Compose，色值以 ARGB 存放，UI 层再转成 Color。
data class Theme(
    val id: String,
    val name: String,
    val background: Long,
    val text: Long,
    val panel: Long,
    val accent: Long,
    val matchBg: Long,
)

object ReaderThemes {
    // 需求只规定背景与文字色，panel/accent/matchBg 为在此基础上的派生色。
    val PaperWhite = Theme(
        id = "paper_white",
        name = "纸白",
        background = 0xFFFFFFFF,
        text = 0xFF1A1A1A,
        panel = 0xFFF4F1EA,
        accent = 0xFF8C6A4F,
        matchBg = 0xFFFFE08A,
    )

    val WarmYellow = Theme(
        id = "warm_yellow",
        name = "暖黄",
        background = 0xFFF5E9C9,
        text = 0xFF2B2118,
        panel = 0xFFEFE0B8,
        accent = 0xFF8A5A2B,
        matchBg = 0xFFFFD36E,
    )

    val EyeGreen = Theme(
        id = "eye_green",
        name = "护眼绿",
        background = 0xFFCFE8CF,
        text = 0xFF1E2A20,
        panel = 0xFFBDDDBD,
        accent = 0xFF3F7A4E,
        matchBg = 0xFFFFE07A,
    )

    val Parchment = Theme(
        id = "parchment",
        name = "羊皮纸",
        background = 0xFFEFE3CC,
        text = 0xFF3A2E22,
        panel = 0xFFE6D7BB,
        accent = 0xFF8A5A2B,
        matchBg = 0xFFFFD36E,
    )

    val NightBlack = Theme(
        id = "night_black",
        name = "夜间黑",
        background = 0xFF000000,
        text = 0xFFE0E0E0,
        panel = 0xFF1E1E1E,
        accent = 0xFFC9A227,
        matchBg = 0xFF5C4A00,
    )

    val NightGray = Theme(
        id = "night_gray",
        name = "深灰夜间",
        background = 0xFF1C1C1E,
        text = 0xFFCFCFCF,
        panel = 0xFF2C2C2E,
        accent = 0xFFD0A85C,
        matchBg = 0xFF5A4A1A,
    )

    val AntiqueScroll = Theme(
        id = "antique_scroll",
        name = "古卷",
        background = 0xFFD6BE98,
        text = 0xFF1E1711,
        panel = 0xFFC9AE85,
        accent = 0xFF7A4E24,
        matchBg = 0xFFE3B85C,
    )

    val all: List<Theme> = listOf(
        PaperWhite,
        WarmYellow,
        EyeGreen,
        Parchment,
        NightBlack,
        NightGray,
        AntiqueScroll,
    )

    val default: Theme = WarmYellow

    fun byId(id: String?): Theme = all.firstOrNull { it.id == id } ?: default
}
