package com.warehouse.rag.repository

import com.warehouse.rag.config.DatabaseFactory
import com.warehouse.rag.model.DocumentDto
import com.warehouse.rag.model.DocumentStatus
import com.warehouse.rag.pdf.TextChunk
import com.warehouse.rag.util.VectorMath
import java.sql.Statement
import java.sql.Timestamp

data class StoredChunkRecord(
    val chunkId: Long,
    val documentId: Long,
    val documentName: String,
    val pageNumber: Int,
    val chunkIndex: Int,
    val tokenCount: Int,
    val content: String,
    val embedding: List<Double>
)

/** Lưu tài liệu/chunk và đọc các embedding phục vụ truy xuất RAG. */
class DocumentRepository {
    fun createProcessingDocument(fileName: String, totalPages: Int): Long {
        val sql = """
            INSERT INTO documents (file_name, total_pages, chunk_count)
            VALUES (?, ?, 0)
        """.trimIndent()

        DatabaseFactory.getConnection().use { conn ->
            conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).use { stmt ->
                stmt.setString(1, fileName)
                stmt.setInt(2, totalPages)
                stmt.executeUpdate()

                stmt.generatedKeys.use { rs ->
                    if (rs.next()) return rs.getLong(1)
                }
            }
        }
        error("Không lấy được ID của bản ghi documents sau khi insert")
    }

    fun saveChunksAndMarkReady(
        documentId: Long,
        chunksWithEmbeddings: List<Pair<TextChunk, List<Double>>>
    ) {
        val insertChunkSql = """
            INSERT INTO document_chunks
                (document_id, page_number, chunk_index, content, embedding_json)
            VALUES (?, ?, ?, ?, ?)
        """.trimIndent()

        val updateDocSql = """
            UPDATE documents
            SET chunk_count = ?
            WHERE id = ?
        """.trimIndent()

        val totalChunks = chunksWithEmbeddings.size

        // Ghi chunk và cập nhật số lượng trong cùng transaction để không lộ tài liệu lưu dở.
        DatabaseFactory.getConnection().use { conn ->
            conn.autoCommit = false
            try {
                conn.prepareStatement(insertChunkSql).use { chunkStmt ->
                    for ((chunk, vector) in chunksWithEmbeddings) {
                        chunkStmt.setLong(1, documentId)
                        chunkStmt.setInt(2, chunk.pageNumber)
                        chunkStmt.setInt(3, chunk.chunkIndex)
                        chunkStmt.setString(4, chunk.content)
                        chunkStmt.setString(5, VectorMath.toJson(vector))
                        chunkStmt.addBatch()
                    }
                    chunkStmt.executeBatch()
                }

                conn.prepareStatement(updateDocSql).use { docStmt ->
                    docStmt.setInt(1, totalChunks)
                    docStmt.setLong(2, documentId)
                    docStmt.executeUpdate()
                }

                conn.commit()
            } catch (ex: Exception) {
                conn.rollback()
                throw ex
            } finally {
                conn.autoCommit = true
            }
        }
    }

    fun markFailed(documentId: Long) {
        val sql = "UPDATE documents SET chunk_count = 0 WHERE id = ?"
        DatabaseFactory.getConnection().use { conn ->
            conn.prepareStatement(sql).use { stmt ->
                stmt.setLong(1, documentId)
                stmt.executeUpdate()
            }
        }
    }

    fun findById(id: Long): DocumentDto? {
        val sql = """
            SELECT id, file_name, total_pages, chunk_count, created_at
            FROM documents
            WHERE id = ?
        """.trimIndent()

        DatabaseFactory.getConnection().use { conn ->
            conn.prepareStatement(sql).use { stmt ->
                stmt.setLong(1, id)
                stmt.executeQuery().use { rs ->
                    return if (rs.next()) {
                        mapDocumentRow(
                            id = rs.getLong("id"),
                            fileName = rs.getString("file_name"),
                            totalPages = rs.getInt("total_pages"),
                            chunkCount = rs.getInt("chunk_count"),
                            createdAt = rs.getTimestamp("created_at")
                        )
                    } else {
                        null
                    }
                }
            }
        }
    }

    fun listAll(): List<DocumentDto> {
        val sql = """
            SELECT id, file_name, total_pages, chunk_count, created_at
            FROM documents
            ORDER BY id DESC
        """.trimIndent()

        val result = mutableListOf<DocumentDto>()
        DatabaseFactory.getConnection().use { conn ->
            conn.prepareStatement(sql).use { stmt ->
                stmt.executeQuery().use { rs ->
                    while (rs.next()) {
                        result.add(
                            mapDocumentRow(
                                id = rs.getLong("id"),
                                fileName = rs.getString("file_name"),
                                totalPages = rs.getInt("total_pages"),
                                chunkCount = rs.getInt("chunk_count"),
                                createdAt = rs.getTimestamp("created_at")
                            )
                        )
                    }
                }
            }
        }
        return result
    }

    /** Chỉ lấy chunk thuộc tài liệu đã có dữ liệu; documentId null nghĩa là lấy trên toàn bộ tài liệu. */
    fun getReadyChunks(documentId: Long? = null): List<StoredChunkRecord> {
        val baseSql = StringBuilder(
            """
            SELECT c.id, c.document_id, d.file_name, c.page_number, c.chunk_index,
                   c.content, c.embedding_json
            FROM document_chunks c
            INNER JOIN documents d ON c.document_id = d.id
            WHERE d.chunk_count > 0
            """.trimIndent()
        )
        if (documentId != null) {
            baseSql.append(" AND c.document_id = ?")
        }
        baseSql.append(" ORDER BY c.document_id ASC, c.chunk_index ASC")

        val records = mutableListOf<StoredChunkRecord>()
        DatabaseFactory.getConnection().use { conn ->
            conn.prepareStatement(baseSql.toString()).use { stmt ->
                if (documentId != null) {
                    stmt.setLong(1, documentId)
                }
                stmt.executeQuery().use { rs ->
                    while (rs.next()) {
                        val content = rs.getString("content")
                        val approxTokens = content.split(Regex("\\s+")).filter { it.isNotBlank() }.size
                        records.add(
                            StoredChunkRecord(
                                chunkId = rs.getLong("id"),
                                documentId = rs.getLong("document_id"),
                                documentName = rs.getString("file_name"),
                                pageNumber = rs.getInt("page_number"),
                                chunkIndex = rs.getInt("chunk_index"),
                                tokenCount = approxTokens,
                                content = content,
                                embedding = VectorMath.fromJson(rs.getString("embedding_json") ?: "")
                            )
                        )
                    }
                }
            }
        }
        return records
    }

    private fun mapDocumentRow(
        id: Long,
        fileName: String,
        totalPages: Int,
        chunkCount: Int,
        createdAt: Timestamp?
    ): DocumentDto {
        val status = if (chunkCount > 0) DocumentStatus.READY else DocumentStatus.PROCESSING
        return DocumentDto(
            id = id,
            fileName = fileName,
            totalPages = totalPages,
            totalChunks = chunkCount,
            totalTokens = 0,
            status = status,
            createdAt = createdAt?.toInstant()?.toString()
        )
    }
}
