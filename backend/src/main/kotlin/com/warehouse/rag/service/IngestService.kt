package com.warehouse.rag.service

import com.warehouse.rag.gemini.GeminiClient
import com.warehouse.rag.model.DocumentDto
import com.warehouse.rag.pdf.PdfExtractor
import com.warehouse.rag.pdf.TokenChunker
import com.warehouse.rag.repository.DocumentRepository

class IngestService(
    private val documentRepository: DocumentRepository,
    private val geminiClient: GeminiClient,
    private val targetTokens: Int = 300,
    private val overlapTokens: Int = 40
) {
    /**
     * Trích xuất PDF theo trang, chia nội dung thành chunk, tạo embedding rồi lưu
     * toàn bộ chunk; tài liệu chỉ được xem là sẵn sàng sau khi lưu thành công.
     */
    fun ingestPdf(fileName: String, pdfBytes: ByteArray): DocumentDto {
        val cleanName = fileName.trim().ifEmpty { "warehouse_document.pdf" }
        require(pdfBytes.isNotEmpty()) { "File PDF rỗng" }

        val pages = PdfExtractor.extractPages(pdfBytes)
        require(pages.isNotEmpty()) { "Không trích xuất được nội dung văn bản từ file PDF: $cleanName" }

        val documentId = documentRepository.createProcessingDocument(
            fileName = cleanName,
            totalPages = pages.size
        )

        return try {
            val chunks = TokenChunker.chunkPages(
                pages = pages,
                targetTokens = targetTokens,
                overlapTokens = overlapTokens
            )
            require(chunks.isNotEmpty()) { "Không tạo được chunk nào từ tài liệu: $cleanName" }

            val chunksWithVectors = chunks.map { chunk ->
                val embedding = geminiClient.embedText(chunk.content)
                chunk to embedding
            }

            documentRepository.saveChunksAndMarkReady(
                documentId = documentId,
                chunksWithEmbeddings = chunksWithVectors
            )

            documentRepository.findById(documentId)
                ?: error("Không tìm thấy tài liệu vừa lưu với ID=$documentId")
        } catch (ex: Exception) {
            documentRepository.markFailed(documentId)
            throw ex
        }
    }

    fun listDocuments(): List<DocumentDto> = documentRepository.listAll()
}
