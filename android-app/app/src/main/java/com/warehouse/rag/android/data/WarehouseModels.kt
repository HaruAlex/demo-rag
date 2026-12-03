package com.warehouse.rag.android.data

enum class ChatRoleDto {
    USER,
    ASSISTANT
}

enum class DocumentStatusDto {
    PROCESSING,
    READY,
    FAILED
}

data class DocumentItemDto(
    val id: Long,
    val fileName: String,
    val totalPages: Int,
    val totalChunks: Int,
    val totalTokens: Int,
    val status: DocumentStatusDto,
    val createdAt: String? = null
)

data class CitationItemDto(
    val documentId: Long,
    val documentName: String,
    val pageNumber: Int,
    val score: Double
)

data class ChatMessageItemDto(
    val id: Long? = null,
    val documentId: Long? = null,
    val role: ChatRoleDto,
    val content: String,
    val citations: List<CitationItemDto> = emptyList(),
    val createdAt: String? = null
)

data class ChatAskRequestDto(
    val question: String,
    val documentId: Long? = null
)

data class ChatAskResponseDto(
    val userMessage: ChatMessageItemDto,
    val assistantMessage: ChatMessageItemDto
)

data class UploadDocumentResponseDto(
    val document: DocumentItemDto,
    val message: String
)

data class ApiErrorDto(
    val error: String
)