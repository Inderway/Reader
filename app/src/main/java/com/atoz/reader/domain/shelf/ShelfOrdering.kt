package com.atoz.reader.domain.shelf

enum class ShelfKind { BOOK, FOLDER }

/** 书架排序与拖拽的纯数据模型：文件夹恒在根层，图书通过 folderId 表示所属文件夹（null=根层）。 */
data class ShelfNode(
    val id: Long,
    val kind: ShelfKind,
    val folderId: Long? = null,
    val sortOrder: Int = 0,
)

/**
 * 一次书架整理后的完整结果：root 为根层统一顺序（根层图书 + 文件夹），
 * folderBooks 为每个文件夹内的图书顺序（含空文件夹）。所有 sortOrder 已从 0 连续编号。
 */
data class ShelfArrangement(
    val root: List<ShelfNode>,
    val folderBooks: Map<Long, List<ShelfNode>>,
) {
    fun sortOrderOfRoot(id: Long, kind: ShelfKind): Int? =
        root.firstOrNull { it.id == id && it.kind == kind }?.sortOrder

    fun bookFolderId(bookId: Long): Long? {
        if (root.any { it.kind == ShelfKind.BOOK && it.id == bookId }) return null
        return folderBooks.entries.firstOrNull { (_, books) -> books.any { it.id == bookId } }?.key
    }

    fun sortOrderOfFolderBook(bookId: Long): Int? =
        folderBooks.values.firstNotNullOfOrNull { books -> books.firstOrNull { it.id == bookId }?.sortOrder }
}

/**
 * 书架拖拽的“落点 → 新顺序”计算。输入为当前书架快照与拖拽选择，输出为完整的新排列，
 * 不读写数据库、不依赖时间；2 秒长按只决定调用方选 applyNewFolder 还是 applyRootBeforeBook。
 */
object ShelfOrdering {
    private val rootComparator = compareBy<ShelfNode>({ it.sortOrder }, { it.kind.ordinal }, { it.id })
    private val folderBookComparator = compareBy<ShelfNode>({ it.sortOrder }, { it.id })

    fun normalize(root: List<ShelfNode>, folderBooks: Map<Long, List<ShelfNode>>): ShelfArrangement {
        val sortedRoot = root.asSequence()
            .filter { it.kind == ShelfKind.FOLDER || it.folderId == null }
            .sortedWith(rootComparator)
            .toList()
        val sortedFolders = HashMap<Long, List<ShelfNode>>()
        for (node in sortedRoot) {
            if (node.kind == ShelfKind.FOLDER) {
                sortedFolders[node.id] = (folderBooks[node.id] ?: emptyList())
                    .filter { it.kind == ShelfKind.BOOK }
                    .sortedWith(folderBookComparator)
            }
        }
        return reindex(sortedRoot, sortedFolders)
    }

    /** 按传入列表的当前顺序重新编号 sortOrder（不再按旧 sortOrder 排序），并补齐空文件夹条目。 */
    private fun reindex(root: List<ShelfNode>, folderBooks: Map<Long, List<ShelfNode>>): ShelfArrangement {
        val rootNodes = root.mapIndexed { index, node -> node.copy(folderId = null, sortOrder = index) }
        val folders = LinkedHashMap<Long, List<ShelfNode>>()
        for (node in rootNodes) {
            if (node.kind == ShelfKind.FOLDER) {
                folders[node.id] = (folderBooks[node.id] ?: emptyList())
                    .filter { it.kind == ShelfKind.BOOK }
                    .mapIndexed { index, book -> book.copy(folderId = node.id, sortOrder = index) }
            }
        }
        return ShelfArrangement(rootNodes, folders)
    }

    /** 拖到文件夹封面：把选中的根层图书按当前根层顺序追加到目标文件夹末尾；选中的文件夹留在根层不动。 */
    fun applyFolderDrop(
        root: List<ShelfNode>,
        folderBooks: Map<Long, List<ShelfNode>>,
        draggedRootBookIds: Set<Long>,
        draggedFolderIds: Set<Long>,
        targetFolderId: Long,
    ): ShelfArrangement {
        val working = Working.from(normalize(root, folderBooks))
        val targetBooks = working.folders[targetFolderId] ?: return working.finish()
        val moved = working.root.filter { it.kind == ShelfKind.BOOK && it.id in draggedRootBookIds }
        if (moved.isEmpty()) return working.finish()
        working.root.removeAll { it.kind == ShelfKind.BOOK && it.id in draggedRootBookIds }
        targetBooks.addAll(moved.map { ShelfNode(it.id, ShelfKind.BOOK, targetFolderId, 0) })
        return working.finish()
    }

    /** 根层拖到另一本根层图书上（停留 < 2 秒）：被拖的根层项（图书与文件夹）整体插入到目标书之前。 */
    fun applyRootBeforeBook(
        root: List<ShelfNode>,
        folderBooks: Map<Long, List<ShelfNode>>,
        draggedRootBookIds: Set<Long>,
        draggedFolderIds: Set<Long>,
        targetBookId: Long,
    ): ShelfArrangement {
        val working = Working.from(normalize(root, folderBooks))
        if (targetBookId in draggedRootBookIds) return working.finish()
        val targetExists = working.root.any { it.kind == ShelfKind.BOOK && it.id == targetBookId }
        if (!targetExists) return working.finish()
        val dragged = working.root.filter { it.isDragged(draggedRootBookIds, draggedFolderIds) }
        if (dragged.isEmpty()) return working.finish()
        val remaining = working.root.filterNot { it.isDragged(draggedRootBookIds, draggedFolderIds) }.toMutableList()
        val targetIndex = remaining.indexOfFirst { it.kind == ShelfKind.BOOK && it.id == targetBookId }
        if (targetIndex < 0) return working.finish()
        remaining.addAll(targetIndex, dragged)
        working.root.clear()
        working.root.addAll(remaining)
        return working.finish()
    }

    /** 根层拖到空白处：按原根层列表中的插入下标放置被拖块（下标按原列表 0..size 计）。 */
    fun applyRootPosition(
        root: List<ShelfNode>,
        folderBooks: Map<Long, List<ShelfNode>>,
        draggedRootBookIds: Set<Long>,
        draggedFolderIds: Set<Long>,
        insertIndex: Int,
    ): ShelfArrangement {
        val working = Working.from(normalize(root, folderBooks))
        val total = working.root.size
        val clamped = insertIndex.coerceIn(0, total)
        val dragged = working.root.filter { it.isDragged(draggedRootBookIds, draggedFolderIds) }
        if (dragged.isEmpty()) return working.finish()
        val remaining = working.root.filterNot { it.isDragged(draggedRootBookIds, draggedFolderIds) }.toMutableList()
        val keptBefore = working.root.take(clamped).count { !it.isDragged(draggedRootBookIds, draggedFolderIds) }
        remaining.addAll(keptBefore.coerceIn(0, remaining.size), dragged)
        working.root.clear()
        working.root.addAll(remaining)
        return working.finish()
    }

    /**
     * 根层拖到另一本根层图书上停留 ≥ 2 秒：以目标书原位置新建文件夹，
     * 文件夹内顺序 = 被拖动的根层图书（按根层原顺序）+ 目标书；被拖动的文件夹仍留在根层。
     */
    fun applyNewFolder(
        root: List<ShelfNode>,
        folderBooks: Map<Long, List<ShelfNode>>,
        draggedRootBookIds: Set<Long>,
        targetBookId: Long,
        newFolderId: Long,
    ): ShelfArrangement {
        val working = Working.from(normalize(root, folderBooks))
        if (working.root.any { it.kind == ShelfKind.FOLDER && it.id == newFolderId }) return working.finish()
        if (targetBookId in draggedRootBookIds) return working.finish()
        val targetIndex = working.root.indexOfFirst { it.kind == ShelfKind.BOOK && it.id == targetBookId }
        if (targetIndex < 0) return working.finish()
        val draggedBooks = working.root.filter { it.kind == ShelfKind.BOOK && it.id in draggedRootBookIds }
        if (draggedBooks.isEmpty()) return working.finish()

        val keptBeforeTarget = working.root.take(targetIndex)
            .count { !(it.kind == ShelfKind.BOOK && (it.id in draggedRootBookIds)) }
        val remaining = working.root
            .filterNot { it.kind == ShelfKind.BOOK && (it.id in draggedRootBookIds || it.id == targetBookId) }
            .toMutableList()
        remaining.add(keptBeforeTarget.coerceIn(0, remaining.size), ShelfNode(newFolderId, ShelfKind.FOLDER))
        working.root.clear()
        working.root.addAll(remaining)
        val grouped = draggedBooks.map { ShelfNode(it.id, ShelfKind.BOOK, newFolderId, 0) } +
            ShelfNode(targetBookId, ShelfKind.BOOK, newFolderId, 0)
        working.folders[newFolderId] = grouped.toMutableList()
        return working.finish()
    }

    /** 文件夹小框内拖出到小框之外：把选中的图书按文件夹内原顺序追加到书架根层末尾。 */
    fun applyMoveOutOfFolder(
        root: List<ShelfNode>,
        folderBooks: Map<Long, List<ShelfNode>>,
        folderId: Long,
        draggedBookIds: Set<Long>,
    ): ShelfArrangement {
        val working = Working.from(normalize(root, folderBooks))
        val books = working.folders[folderId] ?: return working.finish()
        val moved = books.filter { it.id in draggedBookIds }
        if (moved.isEmpty()) return working.finish()
        books.removeAll { it.id in draggedBookIds }
        working.root.addAll(moved.map { ShelfNode(it.id, ShelfKind.BOOK, null, 0) })
        return working.finish()
    }

    /** 文件夹小框内拖到另一本书上（按框内规则不新建文件夹）：被拖书整体插入到目标书之前。 */
    fun applyFolderBeforeBook(
        root: List<ShelfNode>,
        folderBooks: Map<Long, List<ShelfNode>>,
        folderId: Long,
        draggedBookIds: Set<Long>,
        targetBookId: Long,
    ): ShelfArrangement {
        val working = Working.from(normalize(root, folderBooks))
        val books = working.folders[folderId] ?: return working.finish()
        if (targetBookId in draggedBookIds) return working.finish()
        if (books.none { it.id == targetBookId }) return working.finish()
        val dragged = books.filter { it.id in draggedBookIds }
        if (dragged.isEmpty()) return working.finish()
        val remaining = books.filterNot { it.id in draggedBookIds }.toMutableList()
        val targetIndex = remaining.indexOfFirst { it.id == targetBookId }
        if (targetIndex < 0) return working.finish()
        remaining.addAll(targetIndex, dragged)
        working.folders[folderId] = remaining
        return working.finish()
    }

    /** 文件夹小框内拖到空白处：按框内原列表下标（0..size）放置被拖书。 */
    fun applyFolderPosition(
        root: List<ShelfNode>,
        folderBooks: Map<Long, List<ShelfNode>>,
        folderId: Long,
        draggedBookIds: Set<Long>,
        insertIndex: Int,
    ): ShelfArrangement {
        val working = Working.from(normalize(root, folderBooks))
        val books = working.folders[folderId] ?: return working.finish()
        val clamped = insertIndex.coerceIn(0, books.size)
        val dragged = books.filter { it.id in draggedBookIds }
        if (dragged.isEmpty()) return working.finish()
        val remaining = books.filterNot { it.id in draggedBookIds }.toMutableList()
        val keptBefore = books.take(clamped).count { it.id !in draggedBookIds }
        remaining.addAll(keptBefore.coerceIn(0, remaining.size), dragged)
        working.folders[folderId] = remaining
        return working.finish()
    }

    private fun ShelfNode.isDragged(draggedBookIds: Set<Long>, draggedFolderIds: Set<Long>): Boolean =
        when (kind) {
            ShelfKind.BOOK -> id in draggedBookIds
            ShelfKind.FOLDER -> id in draggedFolderIds
        }

    private class Working(
        val root: MutableList<ShelfNode>,
        val folders: MutableMap<Long, MutableList<ShelfNode>>,
    ) {
        fun finish(): ShelfArrangement = reindex(root, folders)

        companion object {
            fun from(arrangement: ShelfArrangement): Working = Working(
                root = arrangement.root.toMutableList(),
                folders = arrangement.folderBooks.mapValues { it.value.toMutableList() }.toMutableMap(),
            )
        }
    }
}
