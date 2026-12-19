package dev.whoop4.bloop.cloud

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

/** One stored item; [json] null = deleted (kept as a marker so other phones delete it too). */
data class CloudItem(val id: String, val json: String?)

/** Everything changed since a cursor, oldest first, and the cursor to continue from next time. */
data class CloudChanges(val items: List<CloudItem>, val cursor: String?)

/** Where an account's items live. An interface so the merge can be tested without a server. */
interface CloudStore {
    suspend fun changes(uid: String, cursor: String?): CloudChanges
    suspend fun put(uid: String, items: List<CloudItem>)
    suspend fun deleteAll(uid: String)
}

/** Firestore: users/{uid}/items/{id}. Access is limited to the owner by firebase/firestore.rules. */
class FirestoreStore : CloudStore {
    private val fs = FirebaseFirestore.getInstance().apply {
        // No second copy of health data on disk: Room already holds it.
        firestoreSettings = FirebaseFirestoreSettings.Builder().setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
    }
    private fun items(uid: String) = fs.collection("users").document(uid).collection("items")

    override suspend fun changes(uid: String, cursor: String?): CloudChanges {
        var q: Query = items(uid).orderBy("updatedAt")
        cursor?.split(".")?.let { (s, n) -> q = q.whereGreaterThan("updatedAt", Timestamp(s.toLong(), n.toInt())) }
        val out = ArrayList<CloudItem>()
        var last: DocumentSnapshot? = null
        while (true) {
            val page = withTimeout(TIMEOUT_MS) { (last?.let { q.startAfter(it) } ?: q).limit(PAGE).get(Source.SERVER).await() }
            page.documents.forEach { d -> out += CloudItem(d.id, if (d.getBoolean("deleted") == true) null else d.getString("json")) }
            last = page.documents.lastOrNull() ?: last
            if (page.size() < PAGE) break
        }
        return CloudChanges(out, last?.getTimestamp("updatedAt")?.let { "${it.seconds}.${it.nanoseconds}" } ?: cursor)
    }

    override suspend fun put(uid: String, items: List<CloudItem>) = items.chunked(BATCH).forEach { chunk ->
        val b = fs.batch()
        chunk.forEach { i ->
            b.set(items(uid).document(i.id), mapOf("json" to i.json, "deleted" to (i.json == null), "updatedAt" to FieldValue.serverTimestamp()))
        }
        withTimeout(TIMEOUT_MS) { b.commit().await() }
    }

    override suspend fun deleteAll(uid: String) {
        while (true) {
            val page = withTimeout(TIMEOUT_MS) { items(uid).limit(PAGE).get(Source.SERVER).await() }
            if (page.isEmpty) return
            val b = fs.batch()
            page.documents.forEach { b.delete(it.reference) }
            withTimeout(TIMEOUT_MS) { b.commit().await() }
        }
    }

    private companion object {
        const val PAGE = 300L
        const val BATCH = 100
        const val TIMEOUT_MS = 60_000L
    }
}
