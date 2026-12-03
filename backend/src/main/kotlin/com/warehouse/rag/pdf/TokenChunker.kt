package com.warehouse.rag.pdf

object TokenChunker {
    /**
     * Chia văn bản theo token (ước lượng chuẩn token cho văn bản/tiếng Việt + ký tự/từ),
     * giữ overlap để không đứt mạch ngữ nghĩa giữa các đoạn kế tiếp.
     */
    fun estimateTokens(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0

        val words = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val nonAsciiChars = trimmed.count { it.code > 127 }

        // Với tiếng Việt có dấu, mỗi từ/âm tiết thường tương đương ~1.3 - 1.6 token
        val wordBased = (words.size * 1.35).toInt()
        val charBased = ((trimmed.length - nonAsciiChars) / 4.0 + (nonAsciiChars / 1.8)).toInt()

        return maxOf(1, ((wordBased + charBased) / 2.0).toInt())
    }

    fun chunkPages(
        pages: List<PageContent>,
        targetTokens: Int = 300,
        overlapTokens: Int = 40
    ): List<TextChunk> {
        require(targetTokens > 0) { "targetTokens phải lớn hơn 0" }
        require(overlapTokens >= 0 && overlapTokens < targetTokens) {
            "overlapTokens phải >= 0 và nhỏ hơn targetTokens"
        }

        val chunks = mutableListOf<TextChunk>()
        var globalIndex = 0

        for (page in pages) {
            val pageChunks = splitSinglePage(
                pageNumber = page.pageNumber,
                text = page.text,
                startIndex = globalIndex,
                targetTokens = targetTokens,
                overlapTokens = overlapTokens
            )
            chunks.addAll(pageChunks)
            globalIndex += pageChunks.size
        }

        return chunks
    }

    private fun splitSinglePage(
        pageNumber: Int,
        text: String,
        startIndex: Int,
        targetTokens: Int,
        overlapTokens: Int
    ): List<TextChunk> {
        val units = splitIntoUnits(text)
        if (units.isEmpty()) return emptyList()

        val result = mutableListOf<TextChunk>()
        var currentUnits = mutableListOf<String>()
        var currentTokens = 0
        var nextChunkIndex = startIndex

        for (unit in units) {
            val unitTokens = estimateTokens(unit)

            // Nếu một đơn vị đơn lẻ vượt quá targetTokens, cắt nhỏ theo từ
            if (unitTokens > targetTokens) {
                if (currentUnits.isNotEmpty()) {
                    val content = joinUnits(currentUnits)
                    result.add(
                        TextChunk(
                            pageNumber = pageNumber,
                            chunkIndex = nextChunkIndex++,
                            tokenCount = estimateTokens(content),
                            content = content
                        )
                    )
                    currentUnits = takeOverlapUnits(currentUnits, overlapTokens)
                    currentTokens = currentUnits.sumOf { estimateTokens(it) }
                }

                val wordSlices = splitLongUnitByTokens(unit, targetTokens, overlapTokens)
                for (slice in wordSlices) {
                    result.add(
                        TextChunk(
                            pageNumber = pageNumber,
                            chunkIndex = nextChunkIndex++,
                            tokenCount = estimateTokens(slice),
                            content = slice
                        )
                    )
                }
                currentUnits = mutableListOf()
                currentTokens = 0
                continue
            }

            if (currentTokens + unitTokens > targetTokens && currentUnits.isNotEmpty()) {
                val content = joinUnits(currentUnits)
                result.add(
                    TextChunk(
                        pageNumber = pageNumber,
                        chunkIndex = nextChunkIndex++,
                        tokenCount = estimateTokens(content),
                        content = content
                    )
                )
                currentUnits = takeOverlapUnits(currentUnits, overlapTokens)
                currentTokens = currentUnits.sumOf { estimateTokens(it) }
            }

            currentUnits.add(unit)
            currentTokens += unitTokens
        }

        if (currentUnits.isNotEmpty()) {
            val content = joinUnits(currentUnits)
            result.add(
                TextChunk(
                    pageNumber = pageNumber,
                    chunkIndex = nextChunkIndex,
                    tokenCount = estimateTokens(content),
                    content = content
                )
            )
        }

        return result
    }

    private fun splitIntoUnits(text: String): List<String> {
        return text
            .split(Regex("(?<=\\n)|(?<=[.!?…]\\s+)"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun splitLongUnitByTokens(
        longUnit: String,
        targetTokens: Int,
        overlapTokens: Int
    ): List<String> {
        val words = longUnit.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()

        val slices = mutableListOf<String>()
        var startIdx = 0

        while (startIdx < words.size) {
            val sb = StringBuilder()
            var endIdx = startIdx

            while (endIdx < words.size) {
                val candidate = if (sb.isEmpty()) words[endIdx] else "${sb} ${words[endIdx]}"
                if (estimateTokens(candidate) > targetTokens && sb.isNotEmpty()) {
                    break
                }
                sb.clear()
                sb.append(candidate)
                endIdx++
            }

            if (sb.isEmpty()) {
                sb.append(words[endIdx])
                endIdx++
            }

            slices.add(sb.toString().trim())
            if (endIdx >= words.size) break

            val overlapWords = maxOf(1, (overlapTokens / 1.4).toInt())
            startIdx = maxOf(startIdx + 1, endIdx - overlapWords)
        }

        return slices
    }

    private fun takeOverlapUnits(units: List<String>, overlapTokens: Int): MutableList<String> {
        if (overlapTokens <= 0 || units.isEmpty()) return mutableListOf()

        val selected = ArrayDeque<String>()
        var accumulated = 0

        for (i in units.indices.reversed()) {
            val item = units[i]
            val itemTokens = estimateTokens(item)
            if (accumulated + itemTokens > overlapTokens && selected.isNotEmpty()) {
                break
            }
            selected.addFirst(item)
            accumulated += itemTokens
        }

        return selected.toMutableList()
    }

    private fun joinUnits(units: List<String>): String {
        return units.joinToString("\n") { it.trim() }.trim()
    }
}
