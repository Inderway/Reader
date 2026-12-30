package com.atoz.reader.domain.model

data class TocItem(
    val offset: Int,
    val title: String,
    val ordinal: Int,
    val level: Int = 0,
)
