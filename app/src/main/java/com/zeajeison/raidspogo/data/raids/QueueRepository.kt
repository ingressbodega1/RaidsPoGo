package com.zeajeison.raidspogo.data.raids

import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class QueueBossCount(
    val bossId: String,
    val trainersWaiting: Int,
    val hostsWaiting: Int
)

data class QueueParticipant(
    val ticketId: String,
    val uid: String,
    val status: String,
    val confirmDeadline: Long
)

data class QueueTicket(
    val ticketId: String,
    val bossId: String,
    val kind: String,
    val status: String,
    val requestedParticipants: Int = 0,
    val sessionId: String? = null,
    val sessionStatus: String? = null,
    val hostDeadline: Long? = null,
    val hostUid: String? = null,
    val confirmationStatus: String? = null,
    val confirmDeadline: Long? = null,
    val participants: List<QueueParticipant> = emptyList()
)

data class QueueUserStatus(val tickets: List<QueueTicket>)

sealed interface QueueSocketEvent {
    data class Snapshot(val counts: List<QueueBossCount>) : QueueSocketEvent
    data class CountUpdate(val count: QueueBossCount) : QueueSocketEvent
    data class UserStatus(val status: QueueUserStatus) : QueueSocketEvent
    data class Connection(val connected: Boolean) : QueueSocketEvent
    data class Failure(val message: String) : QueueSocketEvent
}

data class QueueActionResult(
    val ticketId: String? = null,
    val sessionId: String? = null,
    val status: String? = null
)

/**
 * Cliente HTTPS/WebSocket del coordinador Cloudflare.
 * La identidad siempre se obtiene del usuario autenticado en Firebase.
 */
class QueueRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    companion object {
        private const val BASE_URL = "https://raidspogo-queue.zeajeison.workers.dev"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    suspend fun firebaseToken(): String {
        val user = auth.currentUser
            ?: throw IllegalStateException("Tu sesión ha expirado. Inicia sesión nuevamente.")
        return user.getIdToken(false).await().token
            ?: throw IllegalStateException("Firebase no pudo generar el token de sesión.")
    }

    suspend fun join(bossId: String): QueueActionResult =
        post("join", mapOf("bossId" to bossId))

    suspend fun host(bossId: String, requiredParticipants: Int): QueueActionResult =
        post("host", mapOf("bossId" to bossId, "requiredParticipants" to requiredParticipants))

    suspend fun confirmFriendRequest(ticketId: String): QueueActionResult =
        post("confirmFriendRequest", mapOf("ticketId" to ticketId))

    suspend fun invitationSent(sessionId: String): QueueActionResult =
        post("invitationSent", mapOf("sessionId" to sessionId))

    suspend fun leave(ticketId: String): QueueActionResult =
        post("leave", mapOf("ticketId" to ticketId))

    suspend fun myStatus(): QueueUserStatus {
        val response = postRaw("myStatus", emptyMap())
        return parseUserStatus(response)
    }

    fun connect(token: String, onEvent: (QueueSocketEvent) -> Unit): WebSocket {
        val request = Request.Builder()
            .url("$BASE_URL/api/queue/ws")
            .header("Authorization", "Bearer $token")
            .build()

        return client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onEvent(QueueSocketEvent.Connection(true))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val message = JSONObject(text)
                    val data = message.optJSONObject("data") ?: JSONObject()
                    when (message.optString("type")) {
                        "snapshot" -> onEvent(
                            QueueSocketEvent.Snapshot(parseCounts(data.optJSONArray("bosses")))
                        )
                        "count_update" -> onEvent(
                            QueueSocketEvent.CountUpdate(parseCount(data))
                        )
                        "my_status" -> onEvent(
                            QueueSocketEvent.UserStatus(parseUserStatus(data))
                        )
                    }
                } catch (_: Exception) {
                    onEvent(QueueSocketEvent.Failure("Se recibió una actualización de cola inválida."))
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onEvent(QueueSocketEvent.Connection(false))
                if (code == 1008) {
                    onEvent(QueueSocketEvent.Failure("La sesión de Firebase venció. Vuelve a iniciar sesión."))
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onEvent(QueueSocketEvent.Connection(false))
                onEvent(
                    QueueSocketEvent.Failure(
                        t.message ?: "No fue posible conectar con las colas en tiempo real."
                    )
                )
            }
        })
    }

    fun disconnect(socket: WebSocket?) {
        socket?.close(1000, "Pantalla cerrada")
    }

    private suspend fun post(
        action: String,
        fields: Map<String, Any>
    ): QueueActionResult = parseActionResult(postRaw(action, fields))

    private suspend fun postRaw(
        action: String,
        fields: Map<String, Any>
    ): JSONObject {
        val token = firebaseToken()
        val payload = JSONObject().put("action", action)
        fields.forEach { (key, value) -> payload.put(key, value) }
        val body = payload.toString().toRequestBody(
            "application/json; charset=utf-8".toMediaType()
        )
        val request = Request.Builder()
            .url("$BASE_URL/api/queue")
            .header("Authorization", "Bearer $token")
            .post(body)
            .build()

        return withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                val result = if (text.isBlank()) JSONObject() else JSONObject(text)
                if (!response.isSuccessful) {
                    throw IOException(result.optString("error").ifBlank {
                        "El servidor respondió HTTP ${response.code}."
                    })
                }
                result
            }
        }
    }

    private fun parseActionResult(value: JSONObject) = QueueActionResult(
        ticketId = value.optString("ticketId").takeIf { it.isNotBlank() && it != "null" },
        sessionId = value.optString("sessionId").takeIf { it.isNotBlank() && it != "null" },
        status = value.optString("status").takeIf { it.isNotBlank() && it != "null" }
    )

    private fun parseCounts(array: JSONArray?): List<QueueBossCount> {
        if (array == null) return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let { add(parseCount(it)) }
            }
        }
    }

    private fun parseCount(value: JSONObject) = QueueBossCount(
        bossId = value.optString("bossId"),
        trainersWaiting = value.optInt("trainersWaiting"),
        hostsWaiting = value.optInt("hostsWaiting")
    )

    private fun parseUserStatus(value: JSONObject): QueueUserStatus {
        val array = value.optJSONArray("tickets") ?: JSONArray()
        val tickets = buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val participantsJson = item.optJSONArray("participants") ?: JSONArray()
                val participants = buildList {
                    for (participantIndex in 0 until participantsJson.length()) {
                        val participant = participantsJson.optJSONObject(participantIndex) ?: continue
                        add(
                            QueueParticipant(
                                ticketId = participant.optString("ticket_id"),
                                uid = participant.optString("uid"),
                                status = participant.optString("status"),
                                confirmDeadline = participant.optLong("confirm_deadline")
                            )
                        )
                    }
                }
                add(
                    QueueTicket(
                        ticketId = item.optString("ticketId"),
                        bossId = item.optString("bossId"),
                        kind = item.optString("kind"),
                        status = item.optString("status"),
                        requestedParticipants = item.optInt("requestedParticipants"),
                        sessionId = item.optString("sessionId").takeIf { it.isNotBlank() && it != "null" },
                        sessionStatus = item.optString("sessionStatus").takeIf { it.isNotBlank() && it != "null" },
                        hostDeadline = item.optLong("hostDeadline").takeIf { item.has("hostDeadline") && !item.isNull("hostDeadline") && it > 0 },
                        hostUid = item.optString("hostUid").takeIf { it.isNotBlank() && it != "null" },
                        confirmationStatus = item.optString("confirmationStatus").takeIf { it.isNotBlank() && it != "null" },
                        confirmDeadline = item.optLong("confirmDeadline").takeIf { item.has("confirmDeadline") && !item.isNull("confirmDeadline") && it > 0 },
                        participants = participants
                    )
                )
            }
        }
        return QueueUserStatus(tickets)
    }
}
