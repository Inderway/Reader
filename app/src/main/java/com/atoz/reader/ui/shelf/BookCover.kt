package com.atoz.reader.ui.shelf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atoz.reader.data.db.entity.BookEntity
import com.atoz.reader.data.db.entity.FolderEntity
import com.atoz.reader.ui.theme.BookCoverPaper
import com.atoz.reader.ui.theme.FolderCover
import com.atoz.reader.ui.theme.ShelfAccent
import com.atoz.reader.ui.theme.ShelfText
import kotlin.math.max
import kotlin.math.min

private const val COVER_MAX_LINES = 4
private const val COVER_MIN_FONT_SP = 9f
private const val COVER_MAX_FONT_SP = 18f
private const val COVER_LINE_HEIGHT_EM = 1.25f
private val COVER_SHAPE = RoundedCornerShape(2.dp)

@Composable
fun BookCover(book: BookEntity, modifier: Modifier = Modifier, cover: ImageBitmap? = null) {
    CoverBox(title = book.title, background = BookCoverPaper, cover = cover, modifier = modifier) {
        if (book.missing) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "文件缺失",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
fun FolderCover(folder: FolderEntity, modifier: Modifier = Modifier) {
    CoverBox(title = folder.name, background = FolderCover, modifier = modifier)
}

@Composable
private fun CoverBox(
    title: String,
    background: Color,
    modifier: Modifier = Modifier,
    cover: ImageBitmap? = null,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    Box(
        modifier = modifier
            .shadow(elevation = 3.dp, shape = COVER_SHAPE, clip = false)
            .background(background, COVER_SHAPE)
            .clip(COVER_SHAPE),
    ) {
        if (cover != null) {
            // EPUB 自带封面：按 3:4 卡片居中裁切铺满。
            Image(
                bitmap = cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            CoverTitle(
                title = title,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp),
            )
        }
        overlay()
    }
}

/**
 * 书名放在固定 3:4 的封面里，先按可用宽度算出“最多 4 行”能容纳的最大字号，再用可用高度封顶，
 * 这样短书名尽量大、长书名逐步缩小，缩到 9sp 仍放不下就交给 maxLines 省略。
 */
@Composable
private fun CoverTitle(title: String, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val availableWidth = maxWidth.value
        val availableHeight = maxHeight.value
        val units = effectiveWidthUnits(title)
        val widthBound = availableWidth * COVER_MAX_LINES / units
        val heightBound = availableHeight / (COVER_MAX_LINES * COVER_LINE_HEIGHT_EM)
        val fontSize = min(COVER_MAX_FONT_SP, max(COVER_MIN_FONT_SP, min(widthBound, heightBound)))
        Text(
            text = title,
            color = ShelfText,
            fontSize = fontSize.sp,
            lineHeight = (fontSize * COVER_LINE_HEIGHT_EM).sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = COVER_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun effectiveWidthUnits(text: String): Float {
    if (text.isEmpty()) return 1f
    var units = 0f
    var index = 0
    while (index < text.length) {
        val codePoint = text.codePointAt(index)
        // ASCII 字符平均宽度约为汉字的一半多一点。
        units += if (codePoint < 0x80) 0.55f else 1f
        index += Character.charCount(codePoint)
    }
    return max(units, 0.5f)
}

@Composable
fun SelectionBadge(selected: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(18.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension / 2f
        if (selected) {
            drawCircle(color = ShelfAccent, radius = radius, center = center)
            drawCircle(
                color = Color.White.copy(alpha = 0.9f),
                radius = radius - 0.5.dp.toPx(),
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
            val check = Path().apply {
                moveTo(center.x - radius * 0.46f, center.y + radius * 0.02f)
                lineTo(center.x - radius * 0.12f, center.y + radius * 0.36f)
                lineTo(center.x + radius * 0.46f, center.y - radius * 0.34f)
            }
            drawPath(
                path = check,
                color = Color.White,
                style = Stroke(
                    width = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        } else {
            // 先描一圈深色衬底，保证浅色封面和深色封面上都能看清空心圆。
            drawCircle(
                color = Color.Black.copy(alpha = 0.35f),
                radius = radius - 0.75.dp.toPx(),
                center = center,
                style = Stroke(width = 3.dp.toPx()),
            )
            drawCircle(
                color = Color.White,
                radius = radius - 0.75.dp.toPx(),
                center = center,
                style = Stroke(width = 1.75.dp.toPx()),
            )
        }
    }
}
