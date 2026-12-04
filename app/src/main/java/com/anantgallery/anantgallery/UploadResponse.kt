package com.anantgallery.anantgallery

import com.google.gson.annotations.SerializedName

data class UploadResponse(
    @field:SerializedName("ok", alternate = ["success"])
    val ok: Boolean? = false,

    @field:SerializedName("file_id", alternate = ["fileId", "id"])
    val fileId: String? = null,

    @field:SerializedName("file_url", alternate = ["fileUrl", "url", "link", "image", "imageUrl", "path"])
    val fileUrl: String? = null,

    @field:SerializedName("file_size", alternate = ["fileSize", "size"])
    val fileSize: Long? = null,

    @field:SerializedName("error", alternate = ["message"])
    val error: String? = null
)
