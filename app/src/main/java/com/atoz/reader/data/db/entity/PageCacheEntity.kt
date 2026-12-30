package com.atoz.reader.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "page_cache",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["bookId", "layoutKey"], unique = true)],
)
data class PageCacheEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val layoutKey: String,
    // 不含末位哨兵；offsets 长度为 pageCount + 1。
    val pageCount: Int,
    val complete: Boolean,
    val offsets: ByteArray,
    val updatedAt: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PageCacheEntity) return false
        return id == other.id &&
            bookId == other.bookId &&
            layoutKey == other.layoutKey &&
            pageCount == other.pageCount &&
            complete == other.complete &&
            offsets.contentEquals(other.offsets) &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + bookId.hashCode()
        result = 31 * result + layoutKey.hashCode()
        result = 31 * result + pageCount
        result = 31 * result + complete.hashCode()
        result = 31 * result + offsets.contentHashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}
