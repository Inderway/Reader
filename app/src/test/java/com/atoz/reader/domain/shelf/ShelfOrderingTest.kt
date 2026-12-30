package com.atoz.reader.domain.shelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfOrderingTest {

    private fun b(id: Long, sort: Int = 0, folderId: Long? = null) = ShelfNode(id, ShelfKind.BOOK, folderId, sort)
    private fun f(id: Long, sort: Int = 0) = ShelfNode(id, ShelfKind.FOLDER, null, sort)

    private fun rootOrder(arrangement: ShelfArrangement): List<String> =
        arrangement.root.map { if (it.kind == ShelfKind.BOOK) "b${it.id}" else "f${it.id}" }

    private fun folderOrder(arrangement: ShelfArrangement, folderId: Long): List<Long> =
        arrangement.folderBooks.getValue(folderId).map { it.id }

    private fun assertNormalized(arrangement: ShelfArrangement) {
        arrangement.root.forEachIndexed { index, node ->
            assertEquals("root sortOrder at $index", index, node.sortOrder)
            assertNull("root node ${node.kind}${node.id} must have folderId=null", node.folderId)
        }
        val folderIds = arrangement.root.filter { it.kind == ShelfKind.FOLDER }.map { it.id }
        assertEquals(folderIds.toSet(), arrangement.folderBooks.keys)
        arrangement.folderBooks.forEach { (folderId, books) ->
            books.forEachIndexed { index, node ->
                assertEquals(ShelfKind.BOOK, node.kind)
                assertEquals("folder book sortOrder at $index", index, node.sortOrder)
                assertEquals("folder book folderId", folderId, node.folderId)
            }
        }
    }

    /** 根层 [b1, b2, b3, f10]，f10 内有 [b4, b5] */
    private fun sampleRoot(): Pair<List<ShelfNode>, Map<Long, List<ShelfNode>>> =
        listOf(b(1, 0), b(2, 1), b(3, 2), f(10, 3)) to mapOf(10L to listOf(b(4, 0, 10), b(5, 1, 10)))

    @Test
    fun normalizeSortsRootAndFoldersContiguouslyAndFillsEmptyFolders() {
        val arrangement = ShelfOrdering.normalize(
            root = listOf(
                f(20, 0),                 // 空文件夹
                b(2, 5),
                b(1, 5),                  // 与 b2 同 sortOrder，按 id 稳定
                f(10, 5),                 // 与图书同 sortOrder，图书在前
            ),
            folderBooks = mapOf(10L to listOf(b(8, 7, 10), b(7, 3, 10))),
        )
        // sortOrder 0 的 f20 最前；sortOrder 5 中图书按 id 在文件夹之前：b1、b2、f10
        assertEquals(listOf("f20", "b1", "b2", "f10"), rootOrder(arrangement))
        assertEquals(listOf(7L, 8L), folderOrder(arrangement, 10))
        assertTrue(arrangement.folderBooks.getValue(20L).isEmpty())
        assertNormalized(arrangement)
    }

    @Test
    fun insertBeforeTargetInRootMovesBlockBeforeBook() {
        val (root, folders) = sampleRoot()
        // 拖 b2、b3 到 b1 之前
        val moved = ShelfOrdering.applyRootBeforeBook(root, folders, setOf(2L, 3L), emptySet(), targetBookId = 1L)
        assertEquals(listOf("b2", "b3", "b1", "f10"), rootOrder(moved))
        assertNormalized(moved)

        // 拖文件夹 f10 到 b2 之前：被拖块整体移动
        val movedFolder = ShelfOrdering.applyRootBeforeBook(root, folders, emptySet(), setOf(10L), targetBookId = 2L)
        assertEquals(listOf("b1", "f10", "b2", "b3"), rootOrder(movedFolder))
        // 文件夹内容不变
        assertEquals(listOf(4L, 5L), folderOrder(movedFolder, 10))
        assertNormalized(movedFolder)

        // 拖 b1 与 f10 到 b3 之前：块内相对顺序按当前根层顺序（b1 在 f10 前）
        val movedBlock = ShelfOrdering.applyRootBeforeBook(root, folders, setOf(1L), setOf(10L), targetBookId = 3L)
        assertEquals(listOf("b2", "b1", "f10", "b3"), rootOrder(movedBlock))
        assertNormalized(movedBlock)
    }

    @Test
    fun insertBeforeIntoItselfOrMissingTargetIsNoOp() {
        val (root, folders) = sampleRoot()
        val baseline = ShelfOrdering.normalize(root, folders)
        // 目标是自身
        val self = ShelfOrdering.applyRootBeforeBook(root, folders, setOf(2L), emptySet(), targetBookId = 2L)
        assertEquals(rootOrder(baseline), rootOrder(self))
        // 目标不存在
        val missing = ShelfOrdering.applyRootBeforeBook(root, folders, setOf(2L), emptySet(), targetBookId = 99L)
        assertEquals(rootOrder(baseline), rootOrder(missing))
        // 目标 id 是文件夹而不是图书（id 相同）也不应命中
        val folderTarget = ShelfOrdering.applyRootBeforeBook(root, folders, setOf(2L), emptySet(), targetBookId = 10L)
        assertEquals(rootOrder(baseline), rootOrder(folderTarget))
    }

    @Test
    fun moveToRootBlankPositionUsesOriginalInsertIndex() {
        val root = listOf(b(1, 0), b(2, 1), b(3, 2), b(4, 3))
        // 拖 [b2, b4] 到最前（insertIndex=0）
        val toFront = ShelfOrdering.applyRootPosition(root, emptyMap(), setOf(2L, 4L), emptySet(), insertIndex = 0)
        assertEquals(listOf(2L, 4L, 1L, 3L), toFront.root.map { it.id })
        assertNormalized(toFront)

        // 拖 [b2, b4] 到末尾（insertIndex=4）
        val toEnd = ShelfOrdering.applyRootPosition(root, emptyMap(), setOf(2L, 4L), emptySet(), insertIndex = 4)
        assertEquals(listOf(1L, 3L, 2L, 4L), toEnd.root.map { it.id })

        // 拖 [b2, b4] 到 b3 之前（原列表下标 2）：剩余 [b1,b3] 中插到下标 1
        val beforeThird = ShelfOrdering.applyRootPosition(root, emptyMap(), setOf(2L, 4L), emptySet(), insertIndex = 2)
        assertEquals(listOf(1L, 2L, 4L, 3L), beforeThird.root.map { it.id })

        // 下标越界钳制到末尾
        val clamped = ShelfOrdering.applyRootPosition(root, emptyMap(), setOf(1L), emptySet(), insertIndex = 99)
        assertEquals(listOf(2L, 3L, 4L, 1L), clamped.root.map { it.id })
        val clampedNegative = ShelfOrdering.applyRootPosition(root, emptyMap(), setOf(1L), emptySet(), insertIndex = -5)
        assertEquals(listOf(1L, 2L, 3L, 4L), clampedNegative.root.map { it.id })
    }

    @Test
    fun moveRootPositionCanMoveFolderBlockAndKeepsFolderContents() {
        val (root, folders) = sampleRoot()
        val arrangement = ShelfOrdering.applyRootPosition(root, folders, setOf(1L), setOf(10L), insertIndex = 4)
        assertEquals(listOf("b2", "b3", "b1", "f10"), rootOrder(arrangement))
        assertEquals(listOf(4L, 5L), folderOrder(arrangement, 10))
        assertNormalized(arrangement)
    }

    @Test
    fun dropOnFolderMovesAllSelectedBooksIntoFolderEndAndKeepsDraggedFoldersInRoot() {
        val root = listOf(b(1, 0), f(10, 1), b(2, 2), f(20, 3), b(3, 4))
        val folders = mapOf(
            10L to listOf(b(4, 0, 10)),
            20L to listOf(b(5, 0, 20)),
        )
        // 批量：选中的书 b1、b2 与文件夹 f10 一起拖到文件夹 f20 上
        val arrangement = ShelfOrdering.applyFolderDrop(
            root = root,
            folderBooks = folders,
            draggedRootBookIds = setOf(1L, 2L),
            draggedFolderIds = setOf(10L),
            targetFolderId = 20L,
        )
        // 选中的文件夹不能放进文件夹，留在根层；两本书按根层原顺序追加到 f20 末尾
        assertEquals(listOf("f10", "f20", "b3"), rootOrder(arrangement))
        assertEquals(listOf(4L), folderOrder(arrangement, 10))
        assertEquals(listOf(5L, 1L, 2L), folderOrder(arrangement, 20))
        assertEquals(20L, arrangement.bookFolderId(1L))
        assertEquals(20L, arrangement.bookFolderId(2L))
        assertNull(arrangement.bookFolderId(3L))
        assertNormalized(arrangement)
    }

    @Test
    fun dropOnFolderWithOnlyFoldersSelectedIsNoOp() {
        val root = listOf(f(10, 0), f(20, 1), b(1, 2))
        val arrangement = ShelfOrdering.applyFolderDrop(root, emptyMap(), emptySet(), setOf(10L), targetFolderId = 20L)
        assertEquals(listOf("f10", "f20", "b1"), rootOrder(arrangement))
        assertNormalized(arrangement)
    }

    @Test
    fun dropOnMissingFolderIsNoOp() {
        val root = listOf(b(1, 0), b(2, 1))
        val arrangement = ShelfOrdering.applyFolderDrop(root, emptyMap(), setOf(1L), emptySet(), targetFolderId = 99L)
        assertEquals(listOf("b1", "b2"), rootOrder(arrangement))
    }

    @Test
    fun moveOutOfFolderAppendsSelectedBooksToRootEnd() {
        val root = listOf(f(10, 0), b(1, 1))
        val folders = mapOf(10L to listOf(b(4, 0, 10), b(5, 1, 10), b(6, 2, 10)))
        val arrangement = ShelfOrdering.applyMoveOutOfFolder(root, folders, folderId = 10L, draggedBookIds = setOf(4L, 6L))
        // 移出的书按文件夹内原顺序追加到书架末尾
        assertEquals(listOf("f10", "b1", "b4", "b6"), rootOrder(arrangement))
        assertEquals(listOf(5L), folderOrder(arrangement, 10))
        assertNull(arrangement.bookFolderId(4L))
        assertEquals(2, arrangement.sortOrderOfRoot(4L, ShelfKind.BOOK))
        assertEquals(3, arrangement.sortOrderOfRoot(6L, ShelfKind.BOOK))
        assertNormalized(arrangement)
    }

    @Test
    fun moveOutOfFolderWithNoneSelectedIsNoOp() {
        val root = listOf(f(10, 0))
        val folders = mapOf(10L to listOf(b(4, 0, 10)))
        val arrangement = ShelfOrdering.applyMoveOutOfFolder(root, folders, 10L, setOf(99L))
        assertEquals(listOf("f10"), rootOrder(arrangement))
        assertEquals(listOf(4L), folderOrder(arrangement, 10))
    }

    @Test
    fun newFolderGroupsDraggedBooksThenTargetAtTargetPosition() {
        val root = listOf(b(1, 0), b(2, 1), b(3, 2), b(4, 3), f(10, 4))
        val folders = mapOf(10L to listOf(b(5, 0, 10)))
        // 拖 b2、b4 到 b3 上停留 ≥ 2 秒，新建文件夹 20
        val arrangement = ShelfOrdering.applyNewFolder(
            root = root,
            folderBooks = folders,
            draggedRootBookIds = setOf(2L, 4L),
            targetBookId = 3L,
            newFolderId = 20L,
        )
        // 新文件夹占据目标书 b3 原来的位置；b1 在前，f10 在 b3 之后
        assertEquals(listOf("b1", "f20", "f10"), rootOrder(arrangement))
        // 组内顺序：被拖动的书（按根层原顺序 b2、b4）+ 目标书 b3
        assertEquals(listOf(2L, 4L, 3L), folderOrder(arrangement, 20))
        assertEquals(listOf(5L), folderOrder(arrangement, 10))
        assertEquals(20L, arrangement.bookFolderId(2L))
        assertEquals(20L, arrangement.bookFolderId(3L))
        assertEquals(20L, arrangement.bookFolderId(4L))
        assertNormalized(arrangement)
    }

    @Test
    fun newFolderIgnoresDraggedFoldersWhichStayInRootOrder() {
        val root = listOf(f(10, 0), b(1, 1), b(2, 2), b(3, 3))
        val folders = mapOf(10L to listOf(b(7, 0, 10)))
        // 同时选中 b1 与文件夹 f10 拖到 b3：f10 不能进新文件夹，留在根层
        val arrangement = ShelfOrdering.applyNewFolder(
            root = root,
            folderBooks = folders,
            draggedRootBookIds = setOf(1L),
            targetBookId = 3L,
            newFolderId = 20L,
        )
        // 目标 b3 原下标 3；在它之前保留的项 = f10、b2（b1 被拖走）→ 新文件夹插在这两项之后
        assertEquals(listOf("f10", "b2", "f20"), rootOrder(arrangement))
        assertEquals(listOf(1L, 3L), folderOrder(arrangement, 20))
        assertEquals(listOf(7L), folderOrder(arrangement, 10))
        assertNormalized(arrangement)
    }

    @Test
    fun newFolderRequiresBooksAndNonDraggedTarget() {
        val root = listOf(b(1, 0), b(2, 1), f(10, 2))
        // 只拖了文件夹：不能新建文件夹
        val onlyFolders = ShelfOrdering.applyNewFolder(root, emptyMap(), emptySet(), targetBookId = 2L, newFolderId = 20L)
        assertEquals(listOf("b1", "b2", "f10"), rootOrder(onlyFolders))
        assertTrue(!onlyFolders.folderBooks.containsKey(20L))
        // 目标书本身在被拖项中：无操作
        val targetDragged = ShelfOrdering.applyNewFolder(root, emptyMap(), setOf(2L), targetBookId = 2L, newFolderId = 20L)
        assertEquals(listOf("b1", "b2", "f10"), rootOrder(targetDragged))
        // 目标不存在
        val missing = ShelfOrdering.applyNewFolder(root, emptyMap(), setOf(1L), targetBookId = 99L, newFolderId = 20L)
        assertEquals(listOf("b1", "b2", "f10"), rootOrder(missing))
    }

    @Test
    fun folderInternalReorderBeforeBook() {
        val root = listOf(f(10, 0), b(1, 1))
        val folders = mapOf(10L to listOf(b(4, 0, 10), b(5, 1, 10), b(6, 2, 10), b(7, 3, 10)))
        val arrangement = ShelfOrdering.applyFolderBeforeBook(
            root, folders, folderId = 10L, draggedBookIds = setOf(4L, 7L), targetBookId = 6L,
        )
        // 剩余 [b5, b6]，把 [b4, b7] 插到 b6 之前
        assertEquals(listOf(5L, 4L, 7L, 6L), folderOrder(arrangement, 10))
        assertEquals(listOf("f10", "b1"), rootOrder(arrangement))
        assertNormalized(arrangement)
    }

    @Test
    fun folderInternalReorderAtPosition() {
        val root = listOf(f(10, 0))
        val folders = mapOf(10L to listOf(b(4, 0, 10), b(5, 1, 10), b(6, 2, 10), b(7, 3, 10)))
        // 拖 [b4, b7] 到末尾（insertIndex=4）
        val toEnd = ShelfOrdering.applyFolderPosition(root, folders, 10L, setOf(4L, 7L), insertIndex = 4)
        assertEquals(listOf(5L, 6L, 4L, 7L), folderOrder(toEnd, 10))
        // 拖 [b4, b7] 到最前
        val toFront = ShelfOrdering.applyFolderPosition(root, folders, 10L, setOf(4L, 7L), insertIndex = 0)
        assertEquals(listOf(4L, 7L, 5L, 6L), folderOrder(toFront, 10))
        // 拖 [b5] 到 b7 之前（原下标 3）
        val beforeLast = ShelfOrdering.applyFolderPosition(root, folders, 10L, setOf(5L), insertIndex = 3)
        assertEquals(listOf(4L, 6L, 5L, 7L), folderOrder(beforeLast, 10))
        assertNormalized(toEnd)
        assertNormalized(toFront)
        assertNormalized(beforeLast)
    }

    @Test
    fun folderInternalOperationsKeepEmptyFolderEntryAndRejectBadInput() {
        val root = listOf(f(10, 0))
        val emptyFolder = mapOf(10L to emptyList<ShelfNode>())
        val afterEmpty = ShelfOrdering.applyFolderBeforeBook(root, emptyFolder, 10L, setOf(1L), targetBookId = 2L)
        assertTrue(afterEmpty.folderBooks.containsKey(10L))
        assertTrue(afterEmpty.folderBooks.getValue(10L).isEmpty())

        val folders = mapOf(10L to listOf(b(4, 0, 10), b(5, 1, 10)))
        // 目标是自身
        val selfTarget = ShelfOrdering.applyFolderBeforeBook(root, folders, 10L, setOf(4L), targetBookId = 4L)
        assertEquals(listOf(4L, 5L), folderOrder(selfTarget, 10))
        // 未知文件夹
        val unknown = ShelfOrdering.applyFolderPosition(root, folders, 99L, setOf(4L), insertIndex = 1)
        assertEquals(listOf(4L, 5L), folderOrder(unknown, 10))
    }

    @Test
    fun dwellDecisionOnlySelectsBranchAndOrderingIsDeterministic() {
        val root = listOf(b(1, 0), b(2, 1), b(3, 2), b(4, 3))
        // 相同输入重复计算结果完全一致（纯函数，与时间无关）。
        val shortA = ShelfOrdering.applyRootBeforeBook(root, emptyMap(), setOf(2L), emptySet(), targetBookId = 4L)
        val shortB = ShelfOrdering.applyRootBeforeBook(root, emptyMap(), setOf(2L), emptySet(), targetBookId = 4L)
        assertEquals(rootOrder(shortA), rootOrder(shortB))
        assertEquals(listOf("b1", "b3", "b2", "b4"), rootOrder(shortA))

        val longA = ShelfOrdering.applyNewFolder(root, emptyMap(), setOf(2L), targetBookId = 4L, newFolderId = 20L)
        val longB = ShelfOrdering.applyNewFolder(root, emptyMap(), setOf(2L), targetBookId = 4L, newFolderId = 20L)
        assertEquals(rootOrder(longA), rootOrder(longB))
        assertEquals(listOf("b1", "b3", "f20"), rootOrder(longA))
        assertEquals(listOf(2L, 4L), folderOrder(longA, 20))

        // 2 秒分支不改变“其他被拖项”的排序语义：<2s 的分支只是把被拖书插到目标前。
        assertEquals(listOf("b1", "b3", "b2", "b4"), rootOrder(shortA))
    }
}
