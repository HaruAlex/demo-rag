package com.warehouse.rag.pdf

import org.apache.pdfbox.Loader
import org.apache.pdfbox.io.RandomAccessReadBuffer
import org.apache.pdfbox.text.PDFTextStripper

/** Trích xuất PDF dạng văn bản theo trang; không thực hiện OCR cho trang chỉ chứa ảnh. */
object PdfExtractor {
    /** Chuẩn hóa xuống dòng/khoảng trắng và bỏ qua trang không có văn bản trích xuất được. */
    fun extractPages(pdfBytes: ByteArray): List<PageContent> {
        require(pdfBytes.isNotEmpty()) { "Dữ liệu byte của file PDF đang rỗng" }

        Loader.loadPDF(RandomAccessReadBuffer(pdfBytes)).use { document ->
            val totalPages = document.numberOfPages
            val stripper = PDFTextStripper()
            val pages = mutableListOf<PageContent>()

            for (page in 1..totalPages) {
                stripper.startPage = page
                stripper.endPage = page
                val rawText = stripper.getText(document)
                val normalized = rawText
                    .replace("\r\n", "\n")
                    .replace(Regex("[ \t]+"), " ")
                    .replace(Regex("\n{3,}"), "\n\n")
                    .trim()

                if (normalized.isNotEmpty()) {
                    pages.add(
                        PageContent(
                            pageNumber = page,
                            text = normalized
                        )
                    )
                }
            }

            return pages
        }
    }
}
