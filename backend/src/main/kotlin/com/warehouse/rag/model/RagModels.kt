package com.warehouse.rag.model

import kotlinx.serialization.Serializable

/** Vai trò của một tin nhắn trong lịch sử hội thoại. */
@Serializable
enum class ChatRole {
    USER,
    ASSISTANT
}

/** Trạng thái xử lý tài liệu được trả về cho client. */
@Serializable
enum class DocumentStatus {
    PROCESSING,
    READY,
    FAILED
}

/** Thông tin tổng quan của tài liệu, không bao gồm nội dung chunk hay vector. */
@Serializable
data class DocumentDto(
    val id: Long,
    val fileName: String,
    val totalPages: Int,
    val totalChunks: Int,
    val totalTokens: Int,
    val status: DocumentStatus,
    val createdAt: String? = null
)

/** Nguồn trang dùng để đối chiếu câu trả lời; score là điểm rerank, không phải xác suất. */
@Serializable
data class CitationDto(
    val documentId: Long,
    val documentName: String,
    val pageNumber: Int,
    val score: Double
)

/** Tin nhắn hội thoại cùng phạm vi tài liệu và các trích dẫn nếu là câu trả lời. */
@Serializable
data class ChatMessageDto(
    val id: Long? = null,
    val documentId: Long? = null,
    val role: ChatRole,
    val content: String,
    val citations: List<CitationDto> = emptyList(),
    val createdAt: String? = null
)

/** documentId null nghĩa là truy vấn trên tất cả tài liệu sẵn sàng. */
@Serializable
data class ChatRequest(
    val question: String,
    val documentId: Long? = null
)

@Serializable
data class ChatResponse(
    val userMessage: ChatMessageDto,
    val assistantMessage: ChatMessageDto
)

@Serializable
data class UploadDocumentResponse(
    val document: DocumentDto,
    val message: String
)

@Serializable
data class ErrorResponse(
    val error: String
)
