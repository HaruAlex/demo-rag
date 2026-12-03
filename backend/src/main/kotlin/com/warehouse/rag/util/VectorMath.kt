package com.warehouse.rag.util

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.sqrt

object VectorMath {
    private val json = Json { ignoreUnknownKeys = true }

    fun toJson(vector: List<Double>): String = json.encodeToString(vector)

    fun fromJson(embeddingJson: String): List<Double> {
        val trimmed = embeddingJson.trim()
        if (trimmed.isEmpty() || trimmed == "[]") return emptyList()
        return json.decodeFromString<List<Double>>(trimmed)
    }

    /**
     * Đo mức gần nhau về hướng giữa hai embedding; vector rỗng, khác chiều hoặc có độ dài 0
     * không thể so sánh nên được xem là không tương đồng.
     */
    fun cosineSimilarity(vecA: List<Double>, vecB: List<Double>): Double {
        if (vecA.isEmpty() || vecB.isEmpty() || vecA.size != vecB.size) {
            return 0.0
        }

        var dotProduct = 0.0
        var normA = 0.0
        var normB = 0.0

        for (i in vecA.indices) {
            val a = vecA[i]
            val b = vecB[i]
            dotProduct += a * b
            normA += a * a
            normB += b * b
        }

        val denominator = sqrt(normA) * sqrt(normB)
        if (denominator == 0.0) return 0.0

        return dotProduct / denominator
    }
}
