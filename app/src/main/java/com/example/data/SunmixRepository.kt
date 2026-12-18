package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class SunmixRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    private fun preferencesRef(uid: String) =
        db.collection("users").document(uid).collection("settings").document("preferences")

    private fun memoriesCol(uid: String) =
        db.collection("users").document(uid).collection("memories")

    private fun messagesCol(uid: String) =
        db.collection("users").document(uid).collection("messages")

    fun observePreferences(userId: String): Flow<UserPreferences?> = flow {
        val path = "users/$userId/settings/preferences"
        emitAll(
            preferencesRef(userId)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null
                    else snapshot.toObject(
                        UserPreferences::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeMemories(userId: String): Flow<List<MemoryItem>> = flow {
        val path = "users/$userId/memories"
        emitAll(
            memoriesCol(userId)
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        MemoryItem::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeMessages(userId: String): Flow<List<ChatMessage>> = flow {
        val path = "users/$userId/messages"
        emitAll(
            messagesCol(userId)
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureDefaultsInitialized(userId: String): Result<Unit> {
        val prefsPath = "users/$userId/settings/preferences"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }

            val prefsSnapshot = preferencesRef(uid).get().await()
            if (!prefsSnapshot.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "themeMode" to "WHITE",
                    "activeOrbId" to "solar_gold",
                    "selectedProvider" to "Google Gemini",
                    "customBaseUrl" to "",
                    "selectedVoice" to SunmixOptions.DEFAULT_VOICE,
                    "selectedEmotion" to "Adaptive",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                preferencesRef(uid).set(payload).await()
            }

            val memoriesSnapshot = memoriesCol(uid).limit(1).get().await()
            if (memoriesSnapshot.isEmpty) {
                val seedPayload = mapOf(
                    "userId" to uid,
                    "content" to SunmixOptions.DEFAULT_MEMORY_SEED,
                    "pinned" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                memoriesCol(uid).document("seed_creator").set(seedPayload).await()
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, prefsPath)
            Result.failure(e)
        }
    }

    suspend fun updatePreferences(
        userId: String,
        themeMode: String? = null,
        activeOrbId: String? = null,
        selectedProvider: String? = null,
        customBaseUrl: String? = null,
        selectedVoice: String? = null,
        selectedEmotion: String? = null,
    ): Result<Unit> {
        val path = "users/$userId/settings/preferences"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }

            val ref = preferencesRef(uid)
            val snap = ref.get().await()
            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "themeMode" to (themeMode ?: "WHITE"),
                    "activeOrbId" to (activeOrbId ?: "solar_gold").take(64),
                    "selectedProvider" to (selectedProvider ?: "Google Gemini").take(64),
                    "customBaseUrl" to (customBaseUrl ?: "").take(300),
                    "selectedVoice" to (selectedVoice ?: SunmixOptions.DEFAULT_VOICE).take(64),
                    "selectedEmotion" to (selectedEmotion ?: "Adaptive").take(64),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                ref.set(payload).await()
            } else {
                val updates = mutableMapOf<String, Any>(
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (themeMode != null && themeMode in listOf("BLACK", "WHITE")) {
                    updates["themeMode"] = themeMode
                }
                if (!activeOrbId.isNullOrBlank()) {
                    updates["activeOrbId"] = activeOrbId.take(64)
                }
                if (!selectedProvider.isNullOrBlank()) {
                    updates["selectedProvider"] = selectedProvider.take(64)
                }
                if (customBaseUrl != null) {
                    updates["customBaseUrl"] = customBaseUrl.trim().take(300)
                }
                if (!selectedVoice.isNullOrBlank()) {
                    updates["selectedVoice"] = selectedVoice.take(64)
                }
                if (!selectedEmotion.isNullOrBlank()) {
                    updates["selectedEmotion"] = selectedEmotion.take(64)
                }
                ref.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun addMemory(userId: String, content: String): Result<Unit> {
        val trimmed = content.trim().take(500)
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Memory cannot be empty"))
        var docPath = "users/$userId/memories"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val docRef = memoriesCol(uid).document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "content" to trimmed,
                "pinned" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit> {
        if (memoryId.isBlank()) return Result.failure(IllegalArgumentException("Invalid memory ID"))
        val docPath = "users/$userId/memories/$memoryId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            memoriesCol(uid).document(memoryId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun addMessage(
        userId: String,
        role: String,
        content: String,
        providerLabel: String,
        emotionTag: String,
    ): Result<Unit> {
        val safeRole = if (role == "USER") "USER" else "AI"
        val safeContent = content.trim().take(16000)
        if (safeContent.isEmpty()) return Result.failure(IllegalArgumentException("Message cannot be empty"))
        var docPath = "users/$userId/messages"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val docRef = messagesCol(uid).document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "role" to safeRole,
                "content" to safeContent,
                "providerLabel" to providerLabel.ifBlank { "Google Gemini" }.take(64),
                "emotionTag" to emotionTag.ifBlank { "Adaptive" }.take(64),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun clearMessages(userId: String): Result<Unit> {
        val path = "users/$userId/messages"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val snapshot = messagesCol(uid).get().await()
            val batch = db.batch()
            snapshot.documents.forEach { batch.delete(it.reference) }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    companion object {
        fun sortByCreatedAsc(messages: List<ChatMessage>): List<ChatMessage> =
            messages.sortedBy { it.createdAt ?: Timestamp(0, 0) }
    }
}
