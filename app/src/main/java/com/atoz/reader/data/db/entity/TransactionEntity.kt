package com.atoz.reader.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["bookId"])],
)
data class TransactionEntity(
    @PrimaryKey val id: String,
    val bookId: Long,
    val path: String,
    val type: String,
    val state: String,
    val backupPath: String,
    val tmpPath: String,
    val originalSize: Long,
    val originalMtime: Long,
    val originalEncoding: String,
    val newEncoding: String,
    val query: String? = null,
    val replacement: String? = null,
    val hitCount: Int = 0,
    val hitsBlob: ByteArray? = null,
    val createdAt: Long,
    val updatedAt: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TransactionEntity) return false
        return id == other.id &&
            bookId == other.bookId &&
            path == other.path &&
            type == other.type &&
            state == other.state &&
            backupPath == other.backupPath &&
            tmpPath == other.tmpPath &&
            originalSize == other.originalSize &&
            originalMtime == other.originalMtime &&
            originalEncoding == other.originalEncoding &&
            newEncoding == other.newEncoding &&
            query == other.query &&
            replacement == other.replacement &&
            hitCount == other.hitCount &&
            hitsBlob.contentEquals(other.hitsBlob) &&
            createdAt == other.createdAt &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + bookId.hashCode()
        result = 31 * result + path.hashCode()
        result = 31 * result + type.hashCode()
        result = 31 * result + state.hashCode()
        result = 31 * result + backupPath.hashCode()
        result = 31 * result + tmpPath.hashCode()
        result = 31 * result + originalSize.hashCode()
        result = 31 * result + originalMtime.hashCode()
        result = 31 * result + originalEncoding.hashCode()
        result = 31 * result + newEncoding.hashCode()
        result = 31 * result + (query?.hashCode() ?: 0)
        result = 31 * result + (replacement?.hashCode() ?: 0)
        result = 31 * result + hitCount
        result = 31 * result + (hitsBlob?.contentHashCode() ?: 0)
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}
