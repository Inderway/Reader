package com.atoz.reader.ui.shelf

import org.junit.Assert.assertEquals
import org.junit.Test

class DeleteResultMessageTest {

    @Test
    fun uncheckedKeepsOriginalMessage() {
        assertEquals(
            "已移除 2 项书架引用",
            deleteResultMessage(
                selectedCount = 2,
                deleteLocalFiles = false,
                deletedLocalFiles = 0,
                failedLocalFiles = 0,
            ),
        )
        assertEquals(
            "已移除 2 项书架引用",
            deleteResultMessage(
                selectedCount = 2,
                deleteLocalFiles = false,
                deletedLocalFiles = 5,
                failedLocalFiles = 1,
            ),
        )
    }

    @Test
    fun checkedAllSucceededReportsDeletedCount() {
        assertEquals(
            "已移除 1 项书架引用，并删除 4 个本地文件",
            deleteResultMessage(
                selectedCount = 1,
                deleteLocalFiles = true,
                deletedLocalFiles = 4,
                failedLocalFiles = 0,
            ),
        )
    }

    @Test
    fun checkedWithFailuresReportsFailureCount() {
        assertEquals(
            "已移除引用，但 2 个本地文件删除失败",
            deleteResultMessage(
                selectedCount = 3,
                deleteLocalFiles = true,
                deletedLocalFiles = 1,
                failedLocalFiles = 2,
            ),
        )
    }
}
