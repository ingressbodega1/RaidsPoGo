package com.zeajeison.raidspogo.data.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import java.io.ByteArrayOutputStream
import kotlin.math.max

class TrainerCustomizationRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    private fun userDocument() =
        firestore.collection("trainerCustomizations").document(
            auth.currentUser?.uid
                ?: throw IllegalStateException("La sesión ha expirado. Inicia sesión nuevamente.")
        )

    fun listen(
        onFontScaleChanged: (Float) -> Unit,
        onImagesChanged: (Map<String, String>) -> Unit
    ): List<ListenerRegistration> {
        val document = userDocument()
        val settingsListener = document.addSnapshotListener { snapshot, error ->
            if (error != null || snapshot == null || !snapshot.exists()) return@addSnapshotListener
            onFontScaleChanged((snapshot.getDouble("fontScale") ?: 1.0).toFloat().coerceIn(0.8f, 1.3f))
        }
        val imagesListener = document.collection("pokemonImages")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener
                val images = snapshot.documents.mapNotNull { item ->
                    item.getString("imageData")?.let { item.id to it }
                }.toMap()
                onImagesChanged(images)
            }
        return listOf(settingsListener, imagesListener)
    }

    suspend fun saveFontScale(value: Float) {
        val scale = value.coerceIn(0.8f, 1.3f)
        userDocument().set(
            mapOf(
                "fontScale" to scale.toDouble(),
                "updatedAt" to FieldValue.serverTimestamp()
            ),
            SetOptions.merge()
        ).await()
    }

    suspend fun savePokemonImage(bossId: String, imageBytes: ByteArray) {
        require(bossId.isNotBlank() && !bossId.contains('/')) { "Identificador de Pokémon inválido." }
        require(imageBytes.isNotEmpty() && imageBytes.size <= 630_000) {
            "La imagen no se pudo reducir a un tamaño compatible. Prueba con otra imagen."
        }
        userDocument().collection("pokemonImages").document(bossId).set(
            mapOf(
                "imageData" to Base64.encodeToString(imageBytes, Base64.NO_WRAP),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
    }

    suspend fun removePokemonImage(bossId: String) {
        userDocument().collection("pokemonImages").document(bossId).delete().await()
    }

    fun compressImage(context: Context, uri: Uri): ByteArray {
        val sourceBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalArgumentException("No se pudo leer la imagen seleccionada.")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(sourceBytes, 0, sourceBytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "El archivo seleccionado no es una imagen válida." }

        val largest = max(bounds.outWidth, bounds.outHeight)
        val sample = max(1, largest / 1280)
        val decoded = BitmapFactory.decodeByteArray(
            sourceBytes,
            0,
            sourceBytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: throw IllegalArgumentException("No fue posible procesar la imagen.")

        val maxEdge = 640
        val ratio = minOf(1f, maxEdge.toFloat() / max(decoded.width, decoded.height))
        val scaled = if (ratio < 1f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * ratio).toInt().coerceAtLeast(1),
                (decoded.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else decoded

        // WebP con pérdida conserva el canal alfa; JPEG lo elimina y convierte
        // las zonas transparentes en un fondo opaco (a menudo negro).
        fun encode(bitmap: Bitmap, quality: Int): ByteArray =
            ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.WEBP, quality, output)
                output.toByteArray()
            }

        var result = encode(scaled, 82)
        if (result.size > 630_000) result = encode(scaled, 68)
        if (result.size > 630_000) {
            val reduced = Bitmap.createScaledBitmap(
                scaled,
                (scaled.width * 0.75f).toInt().coerceAtLeast(1),
                (scaled.height * 0.75f).toInt().coerceAtLeast(1),
                true
            )
            result = encode(reduced, 65)
            if (reduced !== scaled) reduced.recycle()
        }
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()
        require(result.size <= 630_000) {
            "La imagen es demasiado compleja para guardarla. Selecciona otra imagen."
        }
        return result
    }
}
