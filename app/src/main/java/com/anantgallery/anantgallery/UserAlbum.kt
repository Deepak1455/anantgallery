package com.anantgallery.anantgallery

import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName

@IgnoreExtraProperties
data class UserAlbum(
    @DocumentId
    val id: String = "",
    val uid: String = "",
    val name: String = "",
    val coverImage: String = "",
    @get:PropertyName("createdAt")
    @set:PropertyName("createdAt")
    var createdAtRaw: Any? = null,
) {
    @get:Exclude
    val createdAt: Long
        get() = parseToLong(createdAtRaw) ?: System.currentTimeMillis()
}
