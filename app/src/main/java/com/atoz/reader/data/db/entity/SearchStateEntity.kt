package com.atoz.reader.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

@Entity(
    tableName = "search_state",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SearchStateEntity(
    @PrimaryKey val bookId: Long,
    val query: String,
    val totalCount: Int,
    val storedCount: Int,
    val finished: Boolean,
    val updatedAt: Long,
)
