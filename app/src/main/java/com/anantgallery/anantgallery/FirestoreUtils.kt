package com.anantgallery.anantgallery

import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot

/**
 * Safely parses Firestore timestamp values which can be returned as
 * [Timestamp], [Number] (Long/Double/Int),
 * [Map] (e.g. {seconds=..., nanoseconds=...}), or [String].
 */
fun parseToLong(value: Any?): Long? {
    return when (value) {
        is Timestamp -> value.toDate().time
        is Number -> value.toLong()
        is Map<*, *> -> {
            val seconds = (value["seconds"] ?: value["_seconds"]) as? Number
            if (seconds != null) {
                val nanos = ((value["nanoseconds"] ?: value["_nanoseconds"]) as? Number) ?: 0
                (seconds.toLong() * 1000) + (nanos.toLong() / 1_000_000)
            } else {
                (value["time"] as? Number)?.toLong()
            }
        }
        is String -> value.toLongOrNull()
        else -> null
    }
}

/**
 * Safely parses integer values from Firestore which can be returned as
 * [Number], [String], or nested [Map] (e.g. {count=1}).
 */
fun parseToInt(value: Any?): Int {
    return when (value) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull() ?: 0
        is Map<*, *> -> {
            val count = value["count"] ?: value["unread"] ?: value["unreadCount"] ?: value["value"]
            when (count) {
                is Number -> count.toInt()
                is String -> count.toIntOrNull() ?: 0
                else -> 0
            }
        }
        else -> 0
    }
}

/**
 * Safely deserializes a Firestore document snapshot into an object of class [clazz],
 * logging any deserialization errors without crashing the app.
 */
fun <T> DocumentSnapshot.safeToObject(clazz: Class<T>): T? {
    return try {
        this.toObject(clazz)
    } catch (e: Exception) {
        Log.e("FirestoreUtils", "Failed to deserialize document ${this.id} to ${clazz.simpleName}", e)
        null
    }
}

/**
 * Safely retrieves a field value as Long from a DocumentSnapshot without throwing
 * type mismatch exceptions (e.g., if a field is a Timestamp, Number, Map, or String).
 */
fun DocumentSnapshot.getSafeLong(field: String): Long? {
    val rawValue = try {
        this.get(field, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
    } catch (_: Exception) {
        try {
            this.get(field)
        } catch (_: Exception) {
            null
        }
    }
    return parseToLong(rawValue)
}


