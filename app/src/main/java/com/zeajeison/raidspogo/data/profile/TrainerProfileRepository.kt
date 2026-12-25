package com.zeajeison.raidspogo.data.profile

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

data class TrainerProfile(
    val nickname: String = "",
    val trainerCode: String = ""
)

class TrainerProfileRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    suspend fun loadProfile(): TrainerProfile {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("La sesión ha expirado. Inicia sesión nuevamente.")
        val snapshot = firestore.collection("trainerProfiles").document(uid).get().await()
        return TrainerProfile(
            nickname = snapshot.getString("nickname").orEmpty(),
            trainerCode = snapshot.getString("trainerCode").orEmpty()
        )
    }

    suspend fun loadProfiles(userIds: List<String>): Map<String, TrainerProfile> {
        val ids = userIds.distinct().filter { it.isNotBlank() }
        val profiles = linkedMapOf<String, TrainerProfile>()
        for (uid in ids) {
            val snapshot = firestore.collection("trainerProfiles").document(uid).get().await()
            if (snapshot.exists()) {
                profiles[uid] = TrainerProfile(
                    nickname = snapshot.getString("nickname").orEmpty(),
                    trainerCode = snapshot.getString("trainerCode").orEmpty()
                )
            }
        }
        return profiles
    }

    suspend fun saveProfile(nickname: String, trainerCode: String) {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("La sesión ha expirado. Inicia sesión nuevamente.")
        val profileData = mapOf(
            "nickname" to nickname,
            "trainerCode" to trainerCode,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        firestore.collection("trainerProfiles").document(uid).set(profileData).await()
    }
}
