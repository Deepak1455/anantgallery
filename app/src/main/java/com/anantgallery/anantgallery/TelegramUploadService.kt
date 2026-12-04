package com.anantgallery.anantgallery

import okhttp3.MultipartBody
import okhttp3.RequestBody
import retrofit2.Response
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part

interface TelegramUploadService {

    @Multipart
    @POST("api/upload")
    suspend fun uploadPhoto(
        @Part file: MultipartBody.Part
    ): Response<UploadResponse>

    @Multipart
    @POST("api/upload")
    suspend fun uploadPhotoWithParams(
        @Part file: MultipartBody.Part,
        @Part("caption") caption: RequestBody? = null
    ): Response<UploadResponse>
}
