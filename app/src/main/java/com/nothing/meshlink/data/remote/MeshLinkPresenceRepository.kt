package com.nothing.meshlink.data.remote

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore

/** Updates only the signed-in user's public presence fields. */
class MeshLinkPresenceRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    fun setOnline(online: Boolean, onComplete: (Result<Unit>) -> Unit = {}) {
        val uid = auth.currentUser?.uid
        if (uid == null) {
            onComplete(Result.failure(IllegalStateException("Authentication required.")))
            return
        }
        val fields = mutableMapOf<String, Any>("online" to online)
        if (!online) fields["lastSeenAt"] = FieldValue.serverTimestamp()
        db.collection("users").document(uid).update(fields)
            .addOnSuccessListener { onComplete(Result.success(Unit)) }
            .addOnFailureListener { onComplete(Result.failure(it)) }
    }
}
