package com.warehouse.rag.routes

import com.warehouse.rag.model.ErrorResponse
import com.warehouse.rag.model.UploadDocumentResponse
import com.warehouse.rag.service.IngestService
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.call
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray

/** Khai báo API liệt kê tài liệu và nhận PDF qua multipart upload. */
fun Route.documentRoutes(ingestService: IngestService) {
    route("/api/documents") {
        get {
            val docs = ingestService.listDocuments()
            call.respond(HttpStatusCode.OK, docs)
        }

        post("/upload") {
            var fileName: String? = null
            var pdfBytes: ByteArray? = null

            // Đọc phần file trong multipart và giải phóng từng part sau khi xử lý.
            val multipart = call.receiveMultipart()
            multipart.forEachPart { part ->
                when (part) {
                    is PartData.FileItem -> {
                        fileName = part.originalFileName ?: "document.pdf"
                        pdfBytes = part.provider().readRemaining().readByteArray()
                    }
                    else -> Unit
                }
                part.dispose()
            }

            val bytes = pdfBytes
            if (bytes == null || bytes.isEmpty()) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("Vui lòng gửi file PDF qua trường multipart 'file'")
                )
                return@post
            }

            val resolvedName = fileName ?: "document.pdf"
            if (!resolvedName.lowercase().endsWith(".pdf")) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("Chỉ hỗ trợ file định dạng .pdf")
                )
                return@post
            }

            val doc = ingestService.ingestPdf(
                fileName = resolvedName,
                pdfBytes = bytes
            )

            call.respond(
                HttpStatusCode.Created,
                UploadDocumentResponse(
                    document = doc,
                    message = "Nạp tài liệu '${doc.fileName}' thành công (${doc.totalChunks} chunks)"
                )
            )
        }
    }
}
