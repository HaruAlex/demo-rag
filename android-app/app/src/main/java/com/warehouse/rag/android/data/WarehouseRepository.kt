package com.warehouse.rag.android.data

import com.google.gson.Gson
import com.warehouse.rag.android.BuildConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

class WarehouseRepository(
    baseUrl: String = BuildConfig.BASE_URL
) {
    private val gson = Gson()

    private val api: WarehouseApiService by lazy {
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(logging)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .build()

        Retrofit.Builder()
            .baseUrl(if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/")
            .client(client)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(WarehouseApiService::class.java)
    }

    private fun <T> unwrap(response: Response<T>): Result<T> {
        if (response.isSuccessful) {
            val body = response.body()
            return if (body != null) {
                Result.success(body)
            } else {
                Result.failure(IllegalStateException("Máy chủ trả về dữ liệu rỗng"))
            }
        }
        val errRaw = response.errorBody()?.string().orEmpty()
        val errMsg = runCatching {
            gson.fromJson(errRaw, ApiErrorDto::class.java)?.error
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: errRaw.ifBlank { "Lỗi HTTP ${response.code()}" }
        return Result.failure(IllegalStateException(errMsg))
    }

    suspend fun fetchDocuments(): Result<List<DocumentItemDto>> = runCatching {
        unwrap(api.getDocuments()).getOrThrow()
    }

    suspend fun uploadPdf(fileName: String, pdfBytes: ByteArray): Result<UploadDocumentResponseDto> = runCatching {
        val safeName = if (fileName.lowercase().endsWith(".pdf")) fileName else "$fileName.pdf"
        val body = pdfBytes.toRequestBody("application/pdf".toMediaType())
        val part = MultipartBody.Part.createFormData("file", safeName, body)
        unwrap(api.uploadDocument(part)).getOrThrow()
    }

    suspend fun ask(question: String, documentId: Long?): Result<ChatAskResponseDto> = runCatching {
        unwrap(api.askChat(ChatAskRequestDto(question = question, documentId = documentId))).getOrThrow()
    }

    suspend fun fetchMessages(limit: Int = 50): Result<List<ChatMessageItemDto>> = runCatching {
        unwrap(api.getMessages(limit)).getOrThrow()
    }

    suspend fun clearMessages(): Result<Unit> = runCatching {
        unwrap<Map<String, String>>(api.clearMessages()).getOrThrow()
        Unit
    }
}
