package com.warehouse.rag.repository

import com.warehouse.rag.config.DatabaseFactory
import com.warehouse.rag.model.ChatMessageDto
import com.warehouse.rag.model.ChatRole
import com.warehouse.rag.model.CitationDto
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.sql.Statement
import java.sql.Timestamp

/** Đọc/ghi hội thoại và lưu trích dẫn dưới dạng JSON trong MySQL. */
class ChatRepository(
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    fun saveMessage(
        role: ChatRole,
        content: String,
        citations: List<CitationDto> = emptyList(),
        documentId: Long? = null
    ): ChatMessageDto {
        val citationsJson = if (citations.isEmpty()) null else json.encodeToString(citations)
        val sql = """
            INSERT INTO chat_messages (document_id, role, content, citations_json)
            VALUES (?, ?, ?, ?)
        """.trimIndent()

        var generatedId = 0L
        var createdAt: Timestamp? = null

        DatabaseFactory.getConnection().use { conn ->
            conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).use { stmt ->
                if (documentId != null) stmt.setLong(1, documentId) else stmt.setNull(1, java.sql.Types.BIGINT)
                stmt.setString(2, role.name)
                stmt.setString(3, content)
                if (citationsJson != null) stmt.setString(4, citationsJson) else stmt.setNull(4, java.sql.Types.LONGVARCHAR)
                stmt.executeUpdate()

                stmt.generatedKeys.use { rs ->
                    if (rs.next()) generatedId = rs.getLong(1)
                }
            }
        }

        return ChatMessageDto(
            id = generatedId,
            role = role,
            content = content,
            citations = citations,
            documentId = documentId,
            createdAt = createdAt?.toInstant()?.toString()
        )
    }

    fun listMessages(documentId: Long? = null): List<ChatMessageDto> {
        val sql = if (documentId != null) {
            """
            SELECT id, document_id, role, content, citations_json, created_at
            FROM chat_messages
            WHERE document_id = ?
            ORDER BY id ASC
            """.trimIndent()
        } else {
            """
            SELECT id, document_id, role, content, citations_json, created_at
            FROM chat_messages
            ORDER BY id ASC
            """.trimIndent()
        }

        val items = mutableListOf<ChatMessageDto>()
        DatabaseFactory.getConnection().use { conn ->
            conn.prepareStatement(sql).use { stmt ->
                if (documentId != null) stmt.setLong(1, documentId)
                stmt.executeQuery().use { rs ->
                    while (rs.next()) {
                        val citationsRaw = rs.getString("citations_json")
                        val citations = if (citationsRaw.isNullOrBlank()) {
                            emptyList()
                        } else {
                            runCatching { json.decodeFromString<List<CitationDto>>(citationsRaw) }
                                .getOrDefault(emptyList())
                        }
                        val roleRaw = rs.getString("role") ?: "USER"
                        val roleEnum = runCatching { ChatRole.valueOf(roleRaw.trim().uppercase()) }
                            .getOrDefault(ChatRole.USER)
                        val ts: Timestamp? = rs.getTimestamp("created_at")
                        items.add(
                            ChatMessageDto(
                                id = rs.getLong("id"),
                                role = roleEnum,
                                content = rs.getString("content"),
                                citations = citations,
                                documentId = rs.getLong("document_id").takeIf { !rs.wasNull() },
                                createdAt = ts?.toInstant()?.toString()
                            )
                        )
                    }
                }
            }
        }
        return items
    }

    fun getRecentMessages(
        limit: Int = 20,
        documentId: Long? = null,
        globalOnly: Boolean = false
    ): List<ChatMessageDto> {
        val safeLimit = limit.coerceIn(1, 500)
        // globalOnly chỉ lấy các lượt hỏi trên mọi tài liệu; documentId lọc theo một tài liệu cụ thể.
        val sql = when {
            documentId != null -> """
            SELECT id, document_id, role, content, citations_json, created_at
            FROM chat_messages
            WHERE document_id = ?
            ORDER BY id DESC
            LIMIT ?
            """.trimIndent()
            globalOnly -> """
            SELECT id, document_id, role, content, citations_json, created_at
            FROM chat_messages
            WHERE document_id IS NULL
            ORDER BY id DESC
            LIMIT ?
            """.trimIndent()
            else -> """
            SELECT id, document_id, role, content, citations_json, created_at
            FROM chat_messages
            ORDER BY id DESC
            LIMIT ?
            """.trimIndent()
        }

        val items = mutableListOf<ChatMessageDto>()
        DatabaseFactory.getConnection().use { conn ->
            conn.prepareStatement(sql).use { stmt ->
                if (documentId != null) {
                    stmt.setLong(1, documentId)
                    stmt.setInt(2, safeLimit)
                } else {
                    stmt.setInt(1, safeLimit)
                }
                stmt.executeQuery().use { rs ->
                    while (rs.next()) {
                        val citationsRaw = rs.getString("citations_json")
                        val citations = if (citationsRaw.isNullOrBlank()) {
                            emptyList()
                        } else {
                            runCatching { json.decodeFromString<List<CitationDto>>(citationsRaw) }
                                .getOrDefault(emptyList())
                        }
                        val roleRaw = rs.getString("role") ?: "USER"
                        val roleEnum = runCatching { ChatRole.valueOf(roleRaw.trim().uppercase()) }
                            .getOrDefault(ChatRole.USER)
                        val ts: Timestamp? = rs.getTimestamp("created_at")
                        items.add(
                            ChatMessageDto(
                                id = rs.getLong("id"),
                                role = roleEnum,
                                content = rs.getString("content"),
                                citations = citations,
                                documentId = rs.getLong("document_id").takeIf { !rs.wasNull() },
                                createdAt = ts?.toInstant()?.toString()
                            )
                        )
                    }
                }
            }
        }
        return items.reversed()
    }

    fun clearMessages(documentId: Long? = null) {
        val sql = if (documentId != null) {
            "DELETE FROM chat_messages WHERE document_id = ?"
        } else {
            "DELETE FROM chat_messages"
        }

        DatabaseFactory.getConnection().use { conn ->
            conn.prepareStatement(sql).use { stmt ->
                if (documentId != null) stmt.setLong(1, documentId)
                stmt.executeUpdate()
            }
        }
    }

    fun clearAllMessages() {
        clearMessages(null)
    }
}
