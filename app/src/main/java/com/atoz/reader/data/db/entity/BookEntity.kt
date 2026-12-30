package com.atoz.reader.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "books",
    foreignKeys = [
        ForeignKey(
            entity = FolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["folderId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["path"], unique = true),
        Index(value = ["folderId"]),
    ],
)
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val path: String,
    val title: String,
    val folderId: Long? = null,
    val sortOrder: Int = 0,
    val encoding: String = "UTF-8",
    val fileSize: Long = 0,
    val lastModified: Long = 0,
    val anchor: Long = 0,
    val missing: Boolean = false,
    val addedAt: Long = 0,
    val lastOpenedAt: Long? = null,
)
