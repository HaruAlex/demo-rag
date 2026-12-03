package com.warehouse.rag.routes

import com.warehouse.rag.model.ChatRequest
import com.warehouse.rag.model.ErrorResponse
import com.warehouse.rag.service.RagChatService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

/** Khai báo API hỏi đáp, đọc lịch sử chat và xóa lịch sử. */
fun Route.chatRoutes(ragChatService: RagChatService) {
    route("/api/chat") {
        post {
            val request = call.receive<ChatRequest>()
            // Từ chối câu hỏi rỗng ngay ở biên HTTP thay vì gọi service.
            if (request.question.isBlank()) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("Trường 'question' không được để trống")
                )
                return@post
            }

            val response = ragChatService.ask(request)
            call.respond(HttpStatusCode.OK, response)
        }
    }

    route("/api/messages") {
        get {
            val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 50
            call.respond(HttpStatusCode.OK, ragChatService.getMessages(limit = limit))
        }

        delete {
            ragChatService.clearMessages()
            call.respond(HttpStatusCode.OK, mapOf("status" to "cleared"))
        }
    }
}
