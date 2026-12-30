package com.atoz.reader.ui.transfer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.atoz.reader.data.repo.BookRepository
import com.atoz.reader.transfer.TransferController
import com.atoz.reader.transfer.TransferSnapshot
import com.atoz.reader.transfer.TransferStopReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

data class TransferFinish(val message: String?)

class TransferViewModel(
    private val targetDir: String,
    private val transferController: TransferController,
    private val bookRepository: BookRepository,
) : ViewModel() {

    val state: StateFlow<TransferSnapshot> = transferController.state

    private val _showLeaveConfirm = MutableStateFlow(false)
    val showLeaveConfirm: StateFlow<Boolean> = _showLeaveConfirm.asStateFlow()

    // 非 null 表示本次隔空传书已结束（message 为回书架后要提示的文案，可为空）。
    private val _finished = MutableStateFlow<TransferFinish?>(null)
    val finished: StateFlow<TransferFinish?> = _finished.asStateFlow()

    private var started = false
    private var finalized = false
    private var leaveRequested = false

    init {
        viewModelScope.launch {
            transferController.state.collect { snapshot ->
                if (started && !snapshot.running && snapshot.stopReason != null && !finalized) {
                    finalized = true
                    finalize(snapshot)
                }
            }
        }
        viewModelScope.launch {
            val result = transferController.start(File(targetDir))
            if (result.isSuccess) {
                started = true
                if (leaveRequested) {
                    transferController.requestStop(TransferStopReason.LEFT_PAGE)
                }
                val snapshot = transferController.state.value
                if (!snapshot.running && snapshot.stopReason != null && !finalized) {
                    finalized = true
                    finalize(snapshot)
                }
            } else if (_finished.value == null) {
                _finished.value = TransferFinish("无法启动隔空传书：${result.exceptionOrNull()?.message ?: "未知错误"}")
            }
        }
    }

    /** 结束后把本次上传成功的文件加入书架（同路径跳过），生成回书架后的提示文案。 */
    private suspend fun finalize(snapshot: TransferSnapshot) {
        val paths = snapshot.uploadedFiles.map { it.path }
        val message = if (paths.isEmpty()) {
            null
        } else {
            val result = runCatching { bookRepository.addBooks(paths) }.getOrNull()
            if (result == null) {
                "上传的文件加入书架失败"
            } else {
                val parts = ArrayList<String>()
                if (result.added.isNotEmpty()) parts.add("已加入 ${result.added.size} 本")
                if (result.skipped.isNotEmpty()) {
                    parts.add(result.skipped.joinToString("、") { "《${it.title}》已在书架" })
                }
                parts.joinToString("；").ifEmpty { null }
            }
        }
        _finished.value = TransferFinish(message)
    }

    /** App 内"关闭"按钮或返回键：上传进行中先确认，否则直接停止并收尾。 */
    fun onCloseRequested() {
        if (_finished.value != null) return
        val snapshot = transferController.state.value
        if (started && snapshot.running && snapshot.activeUploads > 0) {
            _showLeaveConfirm.value = true
        } else {
            leavePage()
        }
    }

    fun dismissLeaveConfirm() {
        _showLeaveConfirm.value = false
    }

    fun confirmLeave() {
        _showLeaveConfirm.value = false
        leavePage()
    }

    private fun leavePage() {
        if (_finished.value != null) return
        val snapshot = transferController.state.value
        if (snapshot.running) {
            transferController.requestStop(TransferStopReason.LEFT_PAGE)
        } else if (!started) {
            // 服务尚未启动完成就要求离开：启动完成后立刻停止。
            leaveRequested = true
        }
    }

    /** 离开隔空传书页面即停止服务（服务只在页面存在期间运行）。 */
    fun onScreenDisposed() {
        if (transferController.state.value.running) {
            transferController.requestStop(TransferStopReason.LEFT_PAGE)
        } else if (_finished.value == null) {
            leaveRequested = true
        }
    }

    override fun onCleared() {
        // 兜底：即使界面未能触发 onDispose，也不让服务在后台继续开放端口。
        if (transferController.state.value.running) {
            transferController.requestStop(TransferStopReason.LEFT_PAGE)
        }
    }
}
