package com.warehouse.rag.config

import java.io.File

/** Đọc cấu hình từ biến môi trường hoặc file .env; biến môi trường được ưu tiên. */
object AppConfig {
    private val envFileMap: Map<String, String> by lazy { loadDotEnv() }

    val serverPort: Int = get("SERVER_PORT")?.toIntOrNull() ?: 8080

    val geminiApiKey: String = get("GEMINI_API_KEY")
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it != "your_gemini_api_key_here" }
        ?: error("Thiếu GEMINI_API_KEY. Hãy cấu hình trong biến môi trường hoặc file backend/.env")

    val embeddingModel: String = get("GEMINI_EMBEDDING_MODEL")?.trim().takeUnless { it.isNullOrEmpty() }
        ?: "gemini-embedding-2"

    val chatModel: String = get("GEMINI_CHAT_MODEL")?.trim().takeUnless { it.isNullOrEmpty() }
        ?: "gemini-3.5-flash-lite"

    val mysqlUrl: String = get("MYSQL_URL")?.trim().takeUnless { it.isNullOrEmpty() }
        ?: "jdbc:mysql://localhost:3306/warehouse_rag_v2?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"

    val mysqlUser: String = get("MYSQL_USER")?.trim().takeUnless { it.isNullOrEmpty() }
        ?: "root"

    val mysqlPassword: String = get("MYSQL_PASSWORD") ?: ""

    /** Ưu tiên cấu hình của môi trường triển khai trước giá trị trong file .env. */
    private fun get(key: String): String? {
        return System.getenv(key) ?: envFileMap[key]
    }

    /** Đọc file .env đầu tiên tìm thấy ở thư mục chạy hoặc thư mục backend. */
    private fun loadDotEnv(): Map<String, String> {
        val candidates = listOf(
            File(".env"),
            File("backend/.env")
        )
        val target = candidates.firstOrNull { it.exists() && it.isFile } ?: return emptyMap()

        return target.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains("=") }
            .associate { line ->
                val idx = line.indexOf("=")
                val key = line.substring(0, idx).trim()
                val rawValue = line.substring(idx + 1).trim()
                val value = rawValue.removeSurrounding("\"").removeSurrounding("'")
                key to value
            }
    }
}
