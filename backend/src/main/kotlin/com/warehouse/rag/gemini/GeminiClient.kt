package com.warehouse.rag.gemini

import com.google.genai.Client
import com.google.genai.types.Content
import com.google.genai.types.EmbedContentConfig
import com.google.genai.types.GenerateContentConfig
import com.google.genai.types.Part
import com.warehouse.rag.config.AppConfig
import com.warehouse.rag.model.ChatMessageDto
import com.warehouse.rag.model.ChatRole

/** Đóng gói các lời gọi Gemini dùng để tạo embedding và sinh câu trả lời RAG. */
class GeminiClient(
    private val apiKey: String = AppConfig.geminiApiKey,
    private val embeddingModel: String = AppConfig.embeddingModel,
    private val chatModel: String = AppConfig.chatModel
) {
    private val client: Client = Client.builder()
        .apiKey(apiKey)
        .build()

    /** Tạo embedding có số chiều cố định để có thể so sánh với vector đã lưu. */
    fun embedText(text: String, outputDimensionality: Int = 768): List<Double> {
        val cleaned = text.trim()
        require(cleaned.isNotEmpty()) { "Văn bản đầu vào cho embedding không được rỗng" }

        val config = EmbedContentConfig.builder()
            .outputDimensionality(outputDimensionality)
            .build()

        val response = client.models.embedContent(embeddingModel, cleaned, config)
        val values = response.embeddings()
            ?.orElseThrow { IllegalStateException("Gemini Embedding không trả về danh sách embeddings") }
            ?.firstOrNull()
            ?.values()
            ?.orElseThrow { IllegalStateException("Gemini Embedding trả về vector rỗng") }
            ?: error("Gemini Embedding trả về dữ liệu null")

        return values.map { it.toDouble() }
    }

    fun generateRagAnswer(
        question: String,
        contextBlock: String,
        history: List<ChatMessageDto> = emptyList()
    ): String {
        val systemInstructionText = """
            Bạn là trợ lý AI chuyên về tài liệu quản lý kho (quy trình nhập/xuất, điều kiện bảo quản/kho lạnh, an toàn lao động, xe nâng và PCCC).
            Nguyên tắc trả lời bắt buộc:
            1. Chỉ sử dụng thông tin có trong phần NGỮ CẢNH TÀI LIỆU được cung cấp bên dưới.
            2. Nếu tài liệu không đề cập hoặc không đủ thông tin, hãy trả lời rõ ràng là tài liệu hiện tại không có thông tin này, tuyệt đối không tự bịa số liệu, mã quy trình hay quy định.
            3. Trả lời bằng tiếng Việt rõ ràng, mạch lạc, đúng trọng tâm và nêu rõ tên tài liệu / số trang khi có thể.
            4. Khi ngữ cảnh có nhiều tài liệu, hãy phân biệt rõ thông tin theo từng nguồn; không gộp hoặc tự hòa giải các quy định khác nhau giữa tài liệu.
            5. Lịch sử hội thoại chỉ dùng để hiểu câu hỏi nối tiếp, không phải nguồn thông tin thay thế cho ngữ cảnh tài liệu hiện tại.
            6. Trình bày bằng văn bản thuần, không dùng cú pháp Markdown hoặc LaTeX. Viết nhiệt độ dạng -22°C đến -18°C và tỷ lệ dạng 75% đến 85%.
        """.trimIndent()

        val contents = mutableListOf<Content>()

        // Chỉ giữ một phần lịch sử gần nhất để hỗ trợ câu hỏi nối tiếp mà không làm prompt phình lớn.
        history.takeLast(6).forEach { msg ->
            val geminiRole = when (msg.role) {
                ChatRole.USER -> "user"
                ChatRole.ASSISTANT -> "model"
            }
            contents.add(
                Content.builder()
                    .role(geminiRole)
                    .parts(listOf(Part.fromText(msg.content)))
                    .build()
            )
        }

        val promptWithContext = buildString {
            appendLine("=== NGỮ CẢNH TÀI LIỆU ===")
            if (contextBlock.isBlank()) {
                appendLine("(Không tìm thấy đoạn tài liệu liên quan)")
            } else {
                appendLine(contextBlock)
            }
            appendLine()
            appendLine("=== CÂU HỎI HIỆN TẠI ===")
            appendLine(question.trim())
        }

        contents.add(
            Content.builder()
                .role("user")
                .parts(listOf(Part.fromText(promptWithContext)))
                .build()
        )

        val config = GenerateContentConfig.builder()
            .systemInstruction(
                Content.fromParts(Part.fromText(systemInstructionText))
            )
            .temperature(0.2f)
            .build()

        val response = client.models.generateContent(chatModel, contents, config)
        return response.text()?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "Xin lỗi, hiện tại tôi chưa thể tạo câu trả lời từ tài liệu."
    }
}
