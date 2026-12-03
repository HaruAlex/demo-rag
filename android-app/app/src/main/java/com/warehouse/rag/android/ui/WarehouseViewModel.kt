package com.warehouse.rag.android.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.warehouse.rag.android.data.ChatMessageItemDto
import com.warehouse.rag.android.data.DocumentItemDto
import com.warehouse.rag.android.data.WarehouseRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class WarehouseUiState(
    val documents: List<DocumentItemDto> = emptyList(),
    val selectedDocumentId: Long? = null,
    val messages: List<ChatMessageItemDto> = emptyList(),
    val questionInput: String = "",
    val isLoadingInitial: Boolean = false,
    val isUploading: Boolean = false,
    val isSendingChat: Boolean = false,
    val statusBanner: String? = null,
    val errorMessage: String? = null
)

class WarehouseViewModel(
    private val repository: WarehouseRepository = WarehouseRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(WarehouseUiState())
    val uiState: StateFlow<WarehouseUiState> = _uiState.asStateFlow()

    init {
        refreshAll()
    }

    fun refreshAll() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingInitial = true, errorMessage = null) }
            val docsResult = repository.fetchDocuments()
            val msgsResult = repository.fetchMessages(limit = 50)

            _uiState.update { state ->
                val newDocs = docsResult.getOrElse { state.documents }
                val newMsgs = msgsResult.getOrElse { state.messages }
                val firstErr = docsResult.exceptionOrNull()?.message
                    ?: msgsResult.exceptionOrNull()?.message
                state.copy(
                    documents = newDocs,
                    messages = newMsgs,
                    isLoadingInitial = false,
                    errorMessage = firstErr
                )
            }
        }
    }

    fun selectDocument(documentId: Long?) {
        _uiState.update { it.copy(selectedDocumentId = documentId) }
    }

    fun updateQuestion(value: String) {
        _uiState.update { it.copy(questionInput = value) }
    }

    fun dismissMessages() {
        _uiState.update { it.copy(statusBanner = null, errorMessage = null) }
    }

    fun uploadPdfFromUri(contentResolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isUploading = true, errorMessage = null, statusBanner = null) }
            val readResult = withContext(Dispatchers.IO) {
                runCatching {
                    val name = queryDisplayName(contentResolver, uri) ?: "warehouse-doc.pdf"
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Không thể đọc nội dung file PDF")
                    name to bytes
                }
            }

            readResult.fold(
                onSuccess = { (fileName, bytes) ->
                    repository.uploadPdf(fileName, bytes).fold(
                        onSuccess = { res ->
                            val docs = repository.fetchDocuments().getOrElse { _uiState.value.documents }
                            _uiState.update {
                                it.copy(
                                    documents = docs,
                                    selectedDocumentId = res.document.id,
                                    isUploading = false,
                                    statusBanner = res.message
                                )
                            }
                        },
                        onFailure = { err ->
                            _uiState.update {
                                it.copy(
                                    isUploading = false,
                                    errorMessage = err.message ?: "Tải tài liệu thất bại"
                                )
                            }
                        }
                    )
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isUploading = false,
                            errorMessage = err.message ?: "Lỗi đọc file từ thiết bị"
                        )
                    }
                }
            )
        }
    }

    fun sendQuestion() {
        val q = _uiState.value.questionInput.trim()
        if (q.isEmpty() || _uiState.value.isSendingChat) return

        val docId = _uiState.value.selectedDocumentId
        _uiState.update {
            it.copy(
                questionInput = "",
                isSendingChat = true,
                errorMessage = null
            )
        }

        viewModelScope.launch {
            repository.ask(question = q, documentId = docId).fold(
                onSuccess = { chatRes ->
                    _uiState.update {
                        it.copy(
                            messages = it.messages + listOf(chatRes.userMessage, chatRes.assistantMessage),
                            isSendingChat = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            questionInput = q,
                            isSendingChat = false,
                            errorMessage = err.message ?: "Gửi câu hỏi thất bại"
                        )
                    }
                }
            )
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            _uiState.update { it.copy(errorMessage = null) }
            repository.clearMessages().fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            messages = emptyList(),
                            statusBanner = "Đã xóa lịch sử hội thoại"
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(errorMessage = err.message ?: "Xóa lịch sử thất bại")
                    }
                }
            )
        }
    }

    private fun queryDisplayName(contentResolver: ContentResolver, uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIdx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(nameIdx)
            }
        }
        return uri.lastPathSegment
    }
}