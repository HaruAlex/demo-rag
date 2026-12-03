package com.warehouse.rag

import com.warehouse.rag.config.AppConfig
import com.warehouse.rag.config.DatabaseFactory
import com.warehouse.rag.gemini.GeminiClient
import com.warehouse.rag.model.ErrorResponse
import com.warehouse.rag.repository.ChatRepository
import com.warehouse.rag.repository.DocumentRepository
import com.warehouse.rag.routes.chatRoutes
import com.warehouse.rag.routes.documentRoutes
import com.warehouse.rag.service.IngestService
import com.warehouse.rag.service.RagChatService
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json

/** Khởi chạy Ktor trên Netty bằng cổng được đọc từ cấu hình ứng dụng. */
fun main() {
    val port = AppConfig.serverPort
    embeddedServer(Netty, port = port, host = "0.0.0.0", module = Application::module)
        .start(wait = true)
}

/** Khởi tạo các dịch vụ dùng chung, plugin HTTP và các endpoint của backend. */
fun Application.module() {
    DatabaseFactory.init()

    val documentRepository = DocumentRepository()
    val chatRepository = ChatRepository()
    val geminiClient = GeminiClient()

    val ingestService = IngestService(
        documentRepository = documentRepository,
        geminiClient = geminiClient,
        targetTokens = 300,
        overlapTokens = 40
    )
    val ragChatService = RagChatService(
        documentRepository = documentRepository,
        chatRepository = chatRepository,
        geminiClient = geminiClient,
        topK = 4,
        minSimilarityScore = 0.25
    )

    install(CallLogging)
    install(CORS) {
        anyHost()
    }
    install(ContentNegotiation) {
        json(
            Json {
                ignoreUnknownKeys = true
                prettyPrint = true
            }
        )
    }
    // Chuyển lỗi đầu vào thành 400; lỗi không dự kiến được ghi log và trả về 500.
    install(StatusPages) {
        exception<IllegalArgumentException> { call, cause ->
            call.respond(
                HttpStatusCode.BadRequest,
                ErrorResponse(cause.message ?: "Dữ liệu đầu vào không hợp lệ")
            )
        }
        exception<Throwable> { call, cause ->
            call.application.environment.log.error("Lỗi xử lý request", cause)
            call.respond(
                HttpStatusCode.InternalServerError,
                ErrorResponse(cause.message ?: "Đã xảy ra lỗi nội bộ máy chủ")
            )
        }
    }

    routing {
        get("/health") {
            call.respondText("OK - Warehouse RAG Backend", ContentType.Text.Plain)
        }
        documentRoutes(ingestService)
        chatRoutes(ragChatService)
    }
}
