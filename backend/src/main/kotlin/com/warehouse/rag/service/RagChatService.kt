package com.warehouse.rag.service

import com.warehouse.rag.gemini.GeminiClient
import com.warehouse.rag.model.ChatMessageDto
import com.warehouse.rag.model.ChatRequest
import com.warehouse.rag.model.ChatResponse
import com.warehouse.rag.model.ChatRole
import com.warehouse.rag.model.CitationDto
import com.warehouse.rag.repository.ChatRepository
import com.warehouse.rag.repository.DocumentRepository
import com.warehouse.rag.repository.StoredChunkRecord
import com.warehouse.rag.util.VectorMath
import kotlin.math.ln

private data class ScoredChunk(
    val chunk: StoredChunkRecord,
    val score: Double,
    val semanticScore: Double,
    val tokenCoverage: Double,
    val matchedCodeCount: Int
)

class RagChatService(
    private val documentRepository: DocumentRepository,
    private val chatRepository: ChatRepository,
    private val geminiClient: GeminiClient,
    private val topK: Int = 6,
    private val minSimilarityScore: Double = 0.25
) {
    private val codePattern = Regex("""\b(?:KL-[A-Z0-9]+|KM-[A-Z0-9]+|KT-[A-Z0-9]+|NK-\d+|XK-\d+|DC-\d+|XH-\d+|HOLD-TEMP|AT-XN|FEFO|FIFO)\b""", RegexOption.IGNORE_CASE)

    fun ask(request: ChatRequest): ChatResponse {
        val question = request.question.trim()
        require(question.isNotEmpty()) { "Câu hỏi không được để trống" }

        val historyBeforeTurn = chatRepository.getRecentMessages(
            limit = 8,
            documentId = request.documentId,
            globalOnly = request.documentId == null
        )
        val savedUserMessage = chatRepository.saveMessage(
            role = ChatRole.USER,
            content = question,
            documentId = request.documentId
        )

        val candidateChunks = documentRepository.getReadyChunks(documentId = request.documentId)
        if (candidateChunks.isEmpty()) {
            val emptyReply = if (request.documentId == null) {
                "Hiện chưa có tài liệu PDF nào ở trạng thái READY trong hệ thống để tra cứu. Vui lòng tải lên tài liệu quản lý kho trước."
            } else {
                "Tài liệu được chọn hiện chưa có nội dung sẵn sàng để tra cứu."
            }
            val savedAssistant = chatRepository.saveMessage(
                role = ChatRole.ASSISTANT,
                content = emptyReply,
                documentId = request.documentId,
                citations = emptyList()
            )
            return ChatResponse(
                userMessage = savedUserMessage,
                assistantMessage = savedAssistant
            )
        }

        val queryVector = geminiClient.embedText(question)
        val queryCodes = codePattern.findAll(question).map { it.value.uppercase() }.toSet()
        val queryTokens = tokenize(question)
        val effectiveTopK = maxOf(topK, if (request.documentId == null) 6 else 4)
        // Lấy tập ứng viên rộng hơn số chunk cuối để hai nhánh retrieval có cơ hội bổ sung kết quả.
        val candidateLimit = maxOf(effectiveTopK * 8, 24)
        val rankedChunks = retrieveAndRerank(
            chunks = candidateChunks,
            queryVector = queryVector,
            queryTokens = queryTokens,
            queryCodes = queryCodes,
            candidateLimit = candidateLimit
        )
        // Cho phép giữ kết quả nhờ ngữ nghĩa, mã chính xác hoặc độ phủ từ khóa cao.
        val relevantChunks = rankedChunks.filter {
            it.semanticScore >= minSimilarityScore ||
                it.matchedCodeCount > 0 ||
                it.tokenCoverage >= 0.5
        }
        val selectedChunks = selectWithMmr(relevantChunks, limit = effectiveTopK)

        if (selectedChunks.isEmpty()) {
            val noRelevantReply = "Tôi chưa tìm thấy đoạn tài liệu đủ liên quan để trả lời câu hỏi này. Bạn có thể thử diễn đạt lại hoặc chọn tài liệu cụ thể để tra cứu."
            val savedAssistant = chatRepository.saveMessage(
                role = ChatRole.ASSISTANT,
                content = noRelevantReply,
                documentId = request.documentId,
                citations = emptyList()
            )
            return ChatResponse(
                userMessage = savedUserMessage,
                assistantMessage = savedAssistant
            )
        }

        val contextBlock = buildContextBlock(selectedChunks)
        val answerText = geminiClient.generateRagAnswer(
            question = question,
            contextBlock = contextBlock,
            history = historyBeforeTurn
        )

        val citations = buildCitations(selectedChunks)

        val savedAssistantMessage = chatRepository.saveMessage(
            role = ChatRole.ASSISTANT,
            content = answerText,
            documentId = request.documentId,
            citations = citations
        )

        return ChatResponse(
            userMessage = savedUserMessage,
            assistantMessage = savedAssistantMessage
        )
    }

    /**
     * Tạo danh sách ứng viên riêng cho tìm kiếm embedding và BM25, sau đó hợp nhất thứ hạng
     * bằng RRF để không phải so sánh trực tiếp hai loại điểm khác thang đo.
     */
    private fun retrieveAndRerank(
        chunks: List<StoredChunkRecord>,
        queryVector: List<Double>,
        queryTokens: Set<String>,
        queryCodes: Set<String>,
        candidateLimit: Int
    ): List<ScoredChunk> {
        val tokenFrequencies = chunks.associate { it.chunkId to tokenFrequencies(it.content) }
        val bm25Scores = calculateBm25Scores(chunks, tokenFrequencies, queryTokens)
        val semanticScores = chunks.associate { chunk ->
            chunk.chunkId to VectorMath.cosineSimilarity(queryVector, chunk.embedding)
        }
        val chunkById = chunks.associateBy { it.chunkId }

        val denseRankedIds = semanticScores.entries
            .sortedByDescending { it.value }
            .take(candidateLimit)
            .map { it.key }
        val lexicalRankedIds = bm25Scores.entries
            .filter { it.value > 0.0 }
            .sortedByDescending { it.value }
            .take(candidateLimit)
            .map { it.key }

        // RRF cộng 1 / (k + thứ hạng) từ mỗi nhánh; k=60 giảm ảnh hưởng quá lớn của vị trí đầu bảng.
        val reciprocalRanks = mutableMapOf<Long, Double>()
        denseRankedIds.forEachIndexed { index, id ->
            reciprocalRanks[id] = (reciprocalRanks[id] ?: 0.0) + 1.0 / (60 + index + 1)
        }
        lexicalRankedIds.forEachIndexed { index, id ->
            reciprocalRanks[id] = (reciprocalRanks[id] ?: 0.0) + 1.0 / (60 + index + 1)
        }

        val maxReciprocalRank = reciprocalRanks.values.maxOrNull() ?: return emptyList()
        return reciprocalRanks.mapNotNull { (id, reciprocalRank) ->
            val chunk = chunkById[id] ?: return@mapNotNull null
            val chunkTokens = tokenFrequencies[id]?.keys.orEmpty()
            val tokenCoverage = if (queryTokens.isEmpty()) {
                0.0
            } else {
                queryTokens.count { it in chunkTokens }.toDouble() / queryTokens.size
            }
            val matchedCodeCount = queryCodes.count { code ->
                codePattern.findAll(chunk.content).any { it.value.equals(code, ignoreCase = true) }
            }
            val normalizedRrf = reciprocalRank / maxReciprocalRank
            // Tinh chỉnh thứ hạng hợp nhất bằng mã quy trình và tỷ lệ từ khóa khớp chính xác.
            val rerankScore = normalizedRrf +
                minOf(0.1, matchedCodeCount * 0.05) +
                tokenCoverage * 0.05

            ScoredChunk(
                chunk = chunk,
                score = rerankScore,
                semanticScore = semanticScores[id] ?: 0.0,
                tokenCoverage = tokenCoverage,
                matchedCodeCount = matchedCodeCount
            )
        }.sortedByDescending { it.score }
    }

    private fun calculateBm25Scores(
        chunks: List<StoredChunkRecord>,
        tokenFrequencies: Map<Long, Map<String, Int>>,
        queryTokens: Set<String>
    ): Map<Long, Double> {
        if (chunks.isEmpty() || queryTokens.isEmpty()) return emptyMap()

        val averageLength = tokenFrequencies.values
            .sumOf { frequencies -> frequencies.values.sum() }
            .toDouble() / chunks.size
        if (averageLength == 0.0) return emptyMap()

        val documentFrequencies = queryTokens.associateWith { token ->
            tokenFrequencies.values.count { token in it }
        }
        // BM25 cân bằng tần suất từ trong chunk với độ hiếm của từ và độ dài chunk.
        val k1 = 1.2
        val b = 0.75

        return chunks.associate { chunk ->
            val frequencies = tokenFrequencies[chunk.chunkId].orEmpty()
            val documentLength = frequencies.values.sum()
            val score = queryTokens.sumOf { token ->
                val termFrequency = frequencies[token] ?: 0
                if (termFrequency == 0) {
                    0.0
                } else {
                    val documentFrequency = documentFrequencies[token] ?: 0
                    val inverseDocumentFrequency = ln(
                        1.0 + (chunks.size - documentFrequency + 0.5) / (documentFrequency + 0.5)
                    )
                    inverseDocumentFrequency *
                        (termFrequency * (k1 + 1.0)) /
                        (termFrequency + k1 * (1.0 - b + b * documentLength / averageLength))
                }
            }
            chunk.chunkId to score
        }
    }

    private fun tokenFrequencies(text: String): Map<String, Int> =
        text.lowercase()
            .split(Regex("""[^\p{L}\p{N}-]+"""))
            .filter { it.length >= 3 }
            .groupingBy { it }
            .eachCount()

    private fun tokenize(text: String): Set<String> = tokenFrequencies(text).keys

    /**
     * MMR ưu tiên mức liên quan (75%) nhưng trừ điểm chunk gần trùng với kết quả đã chọn;
     * thêm phạt nhẹ khi lặp tài liệu để context đa dạng hơn.
     */
    private fun selectWithMmr(candidates: List<ScoredChunk>, limit: Int): List<ScoredChunk> {
        if (candidates.size <= limit) return candidates

        val maxScore = candidates.maxOf { it.score }
        val remaining = candidates.toMutableList()
        val selected = mutableListOf<ScoredChunk>()
        val relevanceWeight = 0.75

        while (selected.size < limit && remaining.isNotEmpty()) {
            val best = remaining.maxBy { candidate ->
                val relevance = candidate.score / maxScore
                val redundancy = selected.maxOfOrNull {
                    VectorMath.cosineSimilarity(candidate.chunk.embedding, it.chunk.embedding)
                }?.coerceIn(0.0, 1.0) ?: 0.0
                val sameDocumentPenalty = if (
                    selected.any { it.chunk.documentId == candidate.chunk.documentId }
                ) {
                    0.1
                } else {
                    0.0
                }
                relevanceWeight * relevance -
                    (1.0 - relevanceWeight) * redundancy -
                    sameDocumentPenalty
            }
            selected.add(best)
            remaining.remove(best)
        }

        return selected
    }

    fun getMessages(limit: Int = 50): List<ChatMessageDto> {
        return chatRepository.getRecentMessages(limit = limit)
    }

    fun clearMessages() {
        chatRepository.clearAllMessages()
    }
    private fun buildContextBlock(items: List<ScoredChunk>): String {
        return items.mapIndexed { idx, item ->
            val c = item.chunk
            """
            [Nguồn ${idx + 1}: ${c.documentName} \vert{} Trang${c.pageNumber} | Chunk #${c.chunkIndex} \vert{} Điểm rerank: ${"%.3f".format(item.score)}]
            ${c.content}
            """.trimIndent()
        }.joinToString("\n\n---\n\n")
    }

    private fun buildCitations(items: List<ScoredChunk>): List<CitationDto> {
        return items
            .groupBy { it.chunk.documentId to it.chunk.pageNumber }
            .map { (_, group) ->
                val best = group.maxBy { it.score }
                CitationDto(
                    documentId = best.chunk.documentId,
                    documentName = best.chunk.documentName,
                    pageNumber = best.chunk.pageNumber,
                    score = kotlin.math.round(best.score * 1000.0) / 1000.0
                )
            }
            .sortedByDescending { it.score }
    }
}

