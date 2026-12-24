package com.zeajeison.raidspogo.data.raids

import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.tasks.await

data class RaidRoom(
    val id: String = "",
    val hostUid: String = "",
    val hostNickname: String = "",
    val bossId: String = "",
    val bossName: String = "",
    val bossCategory: String = "",
    val gymName: String = "",
    val location: String = "",
    val startsAt: Timestamp? = null,
    val expiresAt: Timestamp? = null,
    val weather: String = "SIN_CLIMA",
    val gymTeam: String = "NEUTRAL",
    val mode: String = "REMOTA",
    val status: String = "ESPERANDO",
    val maxRemoteRequests: Int = 10,
    val participantCount: Int = 0,
    val createdAt: Timestamp? = null
)

data class CreateRaidRoomRequest(
    val bossId: String,
    val bossName: String,
    val bossCategory: String,
    val gymName: String,
    val location: String,
    val startsAt: Timestamp,
    val expiresAt: Timestamp,
    val weather: String,
    val gymTeam: String,
    val mode: String,
    val requiredParticipants: Int
)

class RaidRoomRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    companion object {
        const val COLLECTION = "raidRooms"
        const val MAX_REMOTE_REQUESTS = 10
        const val STATUS_WAITING = "ESPERANDO"
    }

    fun listenToRecentRooms(
        onRoomsChanged: (List<RaidRoom>) -> Unit,
        onError: (Exception) -> Unit
    ): ListenerRegistration {
        check(auth.currentUser != null) {
            "Debes iniciar sesión para consultar las incursiones."
        }
        return firestore.collection(COLLECTION)
            .orderBy("createdAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(50)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    onError(error)
                    return@addSnapshotListener
                }
                val rooms = snapshot?.documents.orEmpty().mapNotNull { document ->
                    document.toRaidRoom()
                }
                onRoomsChanged(rooms)
            }
    }

    suspend fun createRoom(request: CreateRaidRoomRequest) {
        val user = auth.currentUser
            ?: throw IllegalStateException("Tu sesión ha expirado. Inicia sesión nuevamente.")

        val profile = firestore.collection("trainerProfiles")
            .document(user.uid)
            .get()
            .await()

        val nickname = profile.getString("nickname").orEmpty().trim()
        val trainerCode = profile.getString("trainerCode").orEmpty()
        if (nickname.isBlank() || !trainerCode.matches(Regex("^[0-9]{12}$"))) {
            throw IllegalStateException(
                "Completa y guarda tu Nickname y Código de Entrenador en Perfil antes de crear una sala."
            )
        }

        val now = Timestamp.now()
        if (request.startsAt <= now) {
            throw IllegalArgumentException("La hora de inicio debe ser futura.")
        }
        if (request.expiresAt <= request.startsAt) {
            throw IllegalArgumentException("El vencimiento debe ser posterior al inicio.")
        }

        val room = hashMapOf<String, Any>(
            "hostUid" to user.uid,
            "hostNickname" to nickname,
            "bossId" to request.bossId,
            "bossName" to request.bossName,
            "bossCategory" to request.bossCategory,
            "gymName" to request.gymName.trim(),
            "location" to request.location.trim(),
            "startsAt" to request.startsAt,
            "expiresAt" to request.expiresAt,
            "weather" to request.weather,
            "gymTeam" to request.gymTeam,
            "mode" to request.mode,
            "status" to STATUS_WAITING,
            "maxRemoteRequests" to MAX_REMOTE_REQUESTS,
            "participantCount" to 0,
            "requiredParticipants" to request.requiredParticipants,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        firestore.collection(COLLECTION).add(room).await()
    }

    private fun com.google.firebase.firestore.DocumentSnapshot.toRaidRoom(): RaidRoom? {
        return runCatching {
            RaidRoom(
                id = id,
                hostUid = getString("hostUid").orEmpty(),
                hostNickname = getString("hostNickname").orEmpty(),
                bossId = getString("bossId").orEmpty(),
                bossName = getString("bossName").orEmpty(),
                bossCategory = getString("bossCategory").orEmpty(),
                gymName = getString("gymName").orEmpty(),
                location = getString("location").orEmpty(),
                startsAt = getTimestamp("startsAt"),
                expiresAt = getTimestamp("expiresAt"),
                weather = getString("weather").orEmpty(),
                gymTeam = getString("gymTeam").orEmpty(),
                mode = getString("mode").orEmpty(),
                status = getString("status").orEmpty(),
                maxRemoteRequests = getLong("maxRemoteRequests")?.toInt() ?: MAX_REMOTE_REQUESTS,
                participantCount = getLong("participantCount")?.toInt() ?: 0,
                createdAt = getTimestamp("createdAt")
            )
        }.getOrNull()
    }
}
