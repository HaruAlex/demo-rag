package com.warehouse.rag.pdf

/** Văn bản đã trích xuất từ một trang PDF; giữ số trang để tạo trích dẫn về sau. */
data class PageContent(
    val pageNumber: Int,
    val text: String
)

/** Đơn vị văn bản được embedding và truy xuất; tokenCount là ước lượng. */
data class TextChunk(
    val pageNumber: Int,
    val chunkIndex: Int,
    val tokenCount: Int,
    val content: String
)
