package com.nothing.meshlink.data.remote

import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query

/**
 * Internet-first message transport. Bluetooth transport remains separate and
 * is selected only by the app's connectivity/failover coordinator.
 */
class MeshLinkMessageRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    data class Message(
        val id: String = "",
        val senderUid: String = "",
        val recipientUid: String = "",
        val text: String = "",
        val status: String = "sent",
        val createdAt: Timestamp? = null,
        val edited: Boolean = false,
        val deleted: Boolean = false
    )

    fun sendText(recipientUid: String, text: String, onComplete: (Result<String>) -> Unit) {
        val senderUid = auth.currentUser?.uid
        if (senderUid == null) {
            onComplete(Result.failure(IllegalStateException("Authentication required.")))
            return
        }
        require(recipientUid.isNotBlank() && recipientUid != senderUid)
        require(text.isNotBlank() && text.length <= 10_000)
        val ref = db.collection("messages").document()
        ref.set(mapOf(
            "senderUid" to senderUid,
            "recipientUid" to recipientUid,
            "text" to text.trim(),
            "status" to "sent",
            "createdAt" to FieldValue.serverTimestamp()
        )).addOnSuccessListener { onComplete(Result.success(ref.id)) }
            .addOnFailureListener { onComplete(Result.failure(it)) }
    }

    /**
     * Two constrained queries are used instead of a broad senderUid query:
     * Firestore rules can prove each result belongs to this conversation.
     */
    fun observeConversation(
        otherUid: String,
        onMessages: (List<Message>) -> Unit,
        onError: (Throwable) -> Unit
    ): ListenerRegistration {
        val uid = requireNotNull(auth.currentUser?.uid) { "Authentication required." }
        require(otherUid.isNotBlank() && otherUid != uid)
        val lock = Any()
        var sent = emptyList<Message>()
        var received = emptyList<Message>()
        fun publish() {
            val merged = synchronized(lock) {
                (sent + received).distinctBy { it.id }
                    .sortedBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
            }
            onMessages(merged)
        }
        fun decode(snapshot: com.google.firebase.firestore.QuerySnapshot?): List<Message> =
            snapshot?.documents.orEmpty().mapNotNull { doc ->
                val sender = doc.getString("senderUid") ?: return@mapNotNull null
                val recipient = doc.getString("recipientUid") ?: return@mapNotNull null
                Message(
                    id = doc.id,
                    senderUid = sender,
                    recipientUid = recipient,
                    text = doc.getString("text").orEmpty(),
                    status = doc.getString("status") ?: "sent",
                    createdAt = doc.getTimestamp("createdAt"),
                    edited = doc.contains("editedAt"),
                    deleted = doc.getBoolean("deleted") == true
                )
            }

        val sentListener = db.collection("messages")
            .whereEqualTo("senderUid", uid)
            .whereEqualTo("recipientUid", otherUid)
            .orderBy("createdAt", Query.Direction.ASCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) { onError(error); return@addSnapshotListener }
                synchronized(lock) { sent = decode(snapshot) }
                publish()
            }
        val receivedListener = db.collection("messages")
            .whereEqualTo("senderUid", otherUid)
            .whereEqualTo("recipientUid", uid)
            .orderBy("createdAt", Query.Direction.ASCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) { onError(error); return@addSnapshotListener }
                synchronized(lock) { received = decode(snapshot) }
                publish()
            }

        return object : ListenerRegistration {
            override fun remove() {
                sentListener.remove()
                receivedListener.remove()
            }
        }
    }

    fun markDelivered(messageId: String, onComplete: (Result<Unit>) -> Unit) =
        updateStatus(messageId, "delivered", "deliveredAt", onComplete)

    fun markRead(messageId: String, onComplete: (Result<Unit>) -> Unit) =
        updateStatus(messageId, "read", "readAt", onComplete)

    private fun updateStatus(
        messageId: String,
        status: String,
        timestampField: String,
        onComplete: (Result<Unit>) -> Unit
    ) {
        if (auth.currentUser == null) {
            onComplete(Result.failure(IllegalStateException("Authentication required.")))
            return
        }
        db.collection("messages").document(messageId)
            .update(mapOf("status" to status, timestampField to FieldValue.serverTimestamp()))
            .addOnSuccessListener { onComplete(Result.success(Unit)) }
            .addOnFailureListener { onComplete(Result.failure(it)) }
    }

    fun editText(messageId: String, text: String, onComplete: (Result<Unit>) -> Unit) {
        require(text.isNotBlank() && text.length <= 10_000)
        updateSenderMessage(messageId, mapOf(
            "text" to text.trim(),
            "editedAt" to FieldValue.serverTimestamp()
        ), onComplete)
    }

    fun softDelete(messageId: String, onComplete: (Result<Unit>) -> Unit) =
        updateSenderMessage(messageId, mapOf("text" to "", "deleted" to true), onComplete)

    private fun updateSenderMessage(
        messageId: String,
        fields: Map<String, Any>,
        onComplete: (Result<Unit>) -> Unit
    ) {
        if (auth.currentUser == null) {
            onComplete(Result.failure(IllegalStateException("Authentication required.")))
            return
        }
        db.collection("messages").document(messageId).update(fields)
            .addOnSuccessListener { onComplete(Result.success(Unit)) }
            .addOnFailureListener { onComplete(Result.failure(it)) }
    }
}
