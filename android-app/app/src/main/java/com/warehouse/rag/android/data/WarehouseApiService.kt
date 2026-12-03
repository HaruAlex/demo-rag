package com.warehouse.rag.android.data

import okhttp3.MultipartBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Query

interface WarehouseApiService {
    @GET("api/documents")
    suspend fun getDocuments(): Response<List<DocumentItemDto>>

    @Multipart
    @POST("api/documents/upload")
    suspend fun uploadDocument(
        @Part file: MultipartBody.Part
    ): Response<UploadDocumentResponseDto>

    @POST("api/chat")
    suspend fun askChat(
        @Body request: ChatAskRequestDto
    ): Response<ChatAskResponseDto>

    @GET("api/messages")
    suspend fun getMessages(
        @Query("limit") limit: Int = 50
    ): Response<List<ChatMessageItemDto>>

    @DELETE("api/messages")
    suspend fun clearMessages(): Response<Map<String, String>>
}
