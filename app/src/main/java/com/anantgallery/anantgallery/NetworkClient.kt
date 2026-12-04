package com.anantgallery.anantgallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

object NetworkClient {

    private const val BASE_URL = "https://anant-gallery.vercel.app/"

    private val dispatcher by lazy {
        Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 16
        }
    }

    private val connectionPool by lazy {
        ConnectionPool(16, 5, TimeUnit.MINUTES)
    }

    private val loggingInterceptor: HttpLoggingInterceptor by lazy {
        HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.HEADERS
        }
    }

    private class EncryptedImageInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val originalRequest = chain.request()
            val request = originalRequest.newBuilder()
                .addHeader("X-Anant-Client", "Android-Secure")
                .build()

            val response = chain.proceed(request)
            val body = response.body ?: return response

            return try {
                val rawBytes = body.bytes()
                var cleanBytes = CryptoSecurityManager.decryptIfEncrypted(rawBytes)

                // SMART HIGH-CLARITY MB REDUCTION ONLY FOR HEAVY PHOTOS (> 1.8 MB)
                if (cleanBytes.size > 1_800_000) {
                    cleanBytes = optimizeHeavyImageBytes(cleanBytes)
                }

                val mediaType = "image/jpeg".toMediaTypeOrNull()
                response.newBuilder()
                    .body(cleanBytes.toResponseBody(mediaType))
                    .header("Content-Type", "image/jpeg")
                    .header("Content-Length", cleanBytes.size.toString())
                    .build()
            } catch (e: Exception) {
                e.printStackTrace()
                response
            }
        }

        private fun optimizeHeavyImageBytes(bytes: ByteArray): ByteArray {
            return try {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)

                val outW = options.outWidth
                val outH = options.outHeight
                val maxDim = maxOf(outW, outH)

                if (maxDim <= 0) return bytes

                // Decode with ARGB_8888 (NEVER RGB_565!)
                val decodeOptions = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }

                val decodedBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
                    ?: return bytes

                // Smooth bilinear scaling if max dimension > 2560px (2.5K QHD)
                val scaledBitmap = if (maxDim > 2560) {
                    val scale = 2560f / maxDim.toFloat()
                    val targetW = (outW * scale).toInt().coerceAtLeast(1)
                    val targetH = (outH * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(decodedBitmap, targetW, targetH, true)
                } else {
                    decodedBitmap
                }

                val baos = ByteArrayOutputStream()
                scaledBitmap.compress(Bitmap.CompressFormat.JPEG, 88, baos)

                if (scaledBitmap != decodedBitmap) {
                    decodedBitmap.recycle()
                }
                scaledBitmap.recycle()

                val result = baos.toByteArray()
                if (result.isNotEmpty()) result else bytes
            } catch (e: Exception) {
                e.printStackTrace()
                bytes
            }
        }
    }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(connectionPool)
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor(EncryptedImageInterceptor())
            .addInterceptor(loggingInterceptor)
            .build()
    }

    val retrofit: Retrofit by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    val telegramUploadService: TelegramUploadService by lazy {
        retrofit.create(TelegramUploadService::class.java)
    }
}
