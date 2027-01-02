package com.nothing.meshlink.data.remote

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query

/**
 * Internet-first message transport. Bluetooth transport remains separate and
 * must only be selected by the app's connectivity/failover coordinator.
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
        val createdAt: Any? = null
    )

    fun sendText(recipientUid: String, text: String, onComplete: (Result<String>) -> Unit) {
        val senderUid = auth.currentUser?.uid
        if (senderUid == null) {
            onComplete(Result.failure(IllegalStateException("Authentication required.")))
            return
        }
        require(recipientUid.isNotBlank() && text.isNotBlank())
        val ref = db.collection("messages").document()
        val payload = mapOf(
            "senderUid" to senderUid,
            "recipientUid" to recipientUid,
            "text" to text.trim(),
            "status" to "sent",
            "createdAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
        )
        ref.set(payload)
            .addOnSuccessListener { onComplete(Result.success(ref.id)) }
            .addOnFailureListener { onComplete(Result.failure(it)) }
    }

    fun observeConversation(
        otherUid: String,
        onMessages: (List<Message>) -> Unit,
        onError: (Throwable) -> Unit
    ): ListenerRegistration {
        val uid = requireNotNull(auth.currentUser?.uid) { "Authentication required." }
        return db.collection("messages")
            .whereIn("senderUid", listOf(uid, otherUid))
            .orderBy("createdAt", Query.Direction.ASCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    onError(error)
                    return@addSnapshotListener
                }
                val messages = snapshot?.documents.orEmpty()
                    .mapNotNull { document ->
                        val sender = document.getString("senderUid") ?: return@mapNotNull null
                        val recipient = document.getString("recipientUid") ?: return@mapNotNull null
                        if (!((sender == uid && recipient == otherUid) ||
                                    (sender == otherUid && recipient == uid))) return@mapNotNull null
                        Message(
                            id = document.id,
                            senderUid = sender,
                            recipientUid = recipient,
                            text = document.getString("text").orEmpty(),
                            status = document.getString("status") ?: "sent",
                            createdAt = document.get("createdAt")
                        )
                    }
                onMessages(messages)
            }
    }
}
