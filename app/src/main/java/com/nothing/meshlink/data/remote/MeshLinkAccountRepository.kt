package com.nothing.meshlink.data.remote

import android.app.Activity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import java.util.concurrent.TimeUnit

/**
 * Internet account foundation. SMS delivery requires the owner's Firebase
 * project, enabled Phone provider, and authorized SMS configuration.
 */
class MeshLinkAccountRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    fun requestPhoneOtp(
        activity: Activity,
        phoneNumberE164: String,
        callbacks: PhoneAuthProvider.OnVerificationStateChangedCallbacks
    ) {
        require(phoneNumberE164.startsWith("+")) {
            "Use an international phone number, for example +95..."
        }
        val options = PhoneAuthOptions.newBuilder(auth)
            .setPhoneNumber(phoneNumberE164)
            .setTimeout(60L, TimeUnit.SECONDS)
            .setActivity(activity)
            .setCallbacks(callbacks)
            .build()
        PhoneAuthProvider.verifyPhoneNumber(options)
    }

    fun verifyOtp(verificationId: String, code: String) {
        require(verificationId.isNotBlank() && code.isNotBlank())
        val credential: PhoneAuthCredential =
            PhoneAuthProvider.getCredential(verificationId, code)
        auth.signInWithCredential(credential)
    }

    /**
     * Atomically reserves a case-insensitive username and creates the user's
     * profile. Phone numbers are not copied into public profile documents.
     */
    fun createProfile(
        usernameInput: String,
        displayName: String,
        bio: String,
        onComplete: (Result<Unit>) -> Unit
    ) {
        val uid = auth.currentUser?.uid
        if (uid == null) {
            onComplete(Result.failure(IllegalStateException("Sign in with phone OTP first.")))
            return
        }

        val username = usernameInput.trim().removePrefix("@").lowercase()
        require(username.matches(Regex("[a-z0-9_]{3,24}"))) {
            "Username must be 3–24 characters: letters, numbers, underscore."
        }

        val usernameRef = db.collection("usernames").document(username)
        val profileRef = db.collection("users").document(uid)
        db.runTransaction { transaction ->
            check(!transaction.get(usernameRef).exists()) { "Username is already taken." }
            transaction.set(usernameRef, mapOf("uid" to uid))
            transaction.set(profileRef, mapOf(
                "uid" to uid,
                "username" to username,
                "displayName" to displayName.trim(),
                "bio" to bio.trim(),
                "photoUrl" to null,
                "createdAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
            ))
        }.addOnSuccessListener { onComplete(Result.success(Unit)) }
            .addOnFailureListener { onComplete(Result.failure(it)) }
    }


    data class PublicUser(
        val uid: String,
        val username: String,
        val displayName: String,
        val bio: String,
        val online: Boolean
    )

    /** Looks up one exact public username without listing the user directory. */
    fun findByUsername(input: String, onComplete: (Result<PublicUser>) -> Unit) {
        val username = input.trim().removePrefix("@").lowercase()
        if (!username.matches(Regex("[a-z0-9_]{3,24}"))) {
            onComplete(Result.failure(IllegalArgumentException("Enter a valid username (3–24 letters, numbers or _).")))
            return
        }
        db.collection("usernames").document(username).get()
            .addOnSuccessListener { usernameDoc ->
                val uid = usernameDoc.getString("uid")
                if (uid.isNullOrBlank()) {
                    onComplete(Result.failure(NoSuchElementException("MeshLink username not found.")))
                } else {
                    db.collection("users").document(uid).get()
                        .addOnSuccessListener { profile ->
                            if (!profile.exists()) {
                                onComplete(Result.failure(NoSuchElementException("MeshLink profile is unavailable.")))
                            } else {
                                onComplete(Result.success(PublicUser(
                                    uid = uid,
                                    username = username,
                                    displayName = profile.getString("displayName").orEmpty(),
                                    bio = profile.getString("bio").orEmpty(),
                                    online = profile.getBoolean("online") == true
                                )))
                            }
                        }
                        .addOnFailureListener { onComplete(Result.failure(it)) }
                }
            }
            .addOnFailureListener { onComplete(Result.failure(it)) }
    }


    fun loadCurrentProfile(onComplete: (Result<PublicUser?>) -> Unit) {
        val uid = auth.currentUser?.uid
        if (uid == null) {
            onComplete(Result.failure(IllegalStateException("Authentication required.")))
            return
        }
        db.collection("users").document(uid).get()
            .addOnSuccessListener { profile ->
                if (!profile.exists()) {
                    onComplete(Result.success(null))
                } else {
                    onComplete(Result.success(PublicUser(
                        uid = uid,
                        username = profile.getString("username").orEmpty(),
                        displayName = profile.getString("displayName").orEmpty(),
                        bio = profile.getString("bio").orEmpty(),
                        online = profile.getBoolean("online") == true
                    )))
                }
            }
            .addOnFailureListener { onComplete(Result.failure(it)) }
    }

    fun signInWithGoogleIdToken(idToken: String, onComplete: (Result<Unit>) -> Unit) {
        if (idToken.isBlank()) {
            onComplete(Result.failure(IllegalArgumentException("Google ID token is missing.")))
            return
        }
        val credential = com.google.firebase.auth.GoogleAuthProvider.getCredential(idToken, null)
        auth.signInWithCredential(credential)
            .addOnSuccessListener { onComplete(Result.success(Unit)) }
            .addOnFailureListener { onComplete(Result.failure(it)) }
    }

    fun signOut() = auth.signOut()
}
