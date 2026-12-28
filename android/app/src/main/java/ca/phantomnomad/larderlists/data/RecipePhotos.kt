package ca.phantomnomad.larderlists.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Recipe photos on this phone, in the app's private storage.
 *
 * - A photo chosen here is saved as "<recipe id>-local.jpg" until it has been uploaded.
 * - A photo from the server (or one this phone uploaded) is kept as "<recipe id>-<server file name>",
 *   so a new photo on the server has a new name and is downloaded again.
 */
class RecipePhotos(private val dir: File) {

    private val _version = MutableStateFlow(0)

    /** Goes up whenever a photo file is added or removed, so screens showing photos can reload them. */
    val version: StateFlow<Int> = _version.asStateFlow()

    fun localFile(recipeId: String): File = File(dir, "$recipeId-local.jpg")

    fun cachedFile(recipeId: String, serverName: String): File = File(dir, "$recipeId-$serverName")

    /** The file to show for a recipe, or null if it has none (or it hasn't been downloaded yet). */
    fun fileFor(recipe: Recipe): File? {
        if (recipe.photoLocal) return localFile(recipe.id).takeIf { it.exists() }
        if (recipe.photo.isBlank()) return null
        return cachedFile(recipe.id, recipe.photo).takeIf { it.exists() }
    }

    /** True when the server has a photo for this recipe that isn't on this phone yet. */
    fun needsDownload(recipe: Recipe): Boolean =
        !recipe.photoLocal && recipe.photo.isNotBlank() && !cachedFile(recipe.id, recipe.photo).exists()

    /**
     * Reads a picked picture, turns it the right way up, shrinks it to at most [MAX_SIDE] pixels on
     * its long side and saves it as this recipe's local photo. Blocks: call it off the main thread.
     */
    fun prepare(context: Context, uri: Uri, recipeId: String) {
        val finished = loadUpright(context, uri, MAX_SIDE)
        dir.mkdirs()
        val tmp = File(dir, "$recipeId-local.tmp")
        tmp.outputStream().use { finished.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        finished.recycle()
        val target = localFile(recipeId)
        target.delete()
        tmp.renameTo(target)
        changed()
    }

    /** After an upload: the local photo becomes the cached copy of the server's file. */
    fun uploaded(recipeId: String, serverName: String) {
        val local = localFile(recipeId)
        if (local.exists() && serverName.isNotBlank()) {
            removeCached(recipeId)
            local.renameTo(cachedFile(recipeId, serverName))
        }
        changed()
    }

    /** Saves a downloaded photo for a recipe, replacing any older one. */
    fun saveDownloaded(recipeId: String, serverName: String, bytes: ByteArray) {
        dir.mkdirs()
        removeCached(recipeId)
        val tmp = File(dir, "$recipeId-download.tmp")
        tmp.writeBytes(bytes)
        tmp.renameTo(cachedFile(recipeId, serverName))
        changed()
    }

    /** Removes the local (not yet uploaded) photo of a recipe. */
    fun removeLocal(recipeId: String) {
        if (localFile(recipeId).delete()) changed()
    }

    /** Removes every photo file of a recipe. */
    fun removeAll(recipeId: String) {
        val files = dir.listFiles { f -> f.name.startsWith("$recipeId-") }.orEmpty()
        if (files.isNotEmpty()) {
            files.forEach { it.delete() }
            changed()
        }
    }

    /** Deletes photo files of recipes that are gone, and older downloads of ones that changed. */
    fun cleanUp(recipes: List<Recipe>) {
        val keep = recipes.flatMap { r ->
            listOfNotNull(
                localFile(r.id).name.takeIf { r.photoLocal },
                cachedFile(r.id, r.photo).name.takeIf { r.photo.isNotBlank() },
            )
        }.toSet()
        // ".tmp" files are photos being written right now: leave them be.
        val stale = dir.listFiles().orEmpty().filter { it.name !in keep && !it.name.endsWith(".tmp") }
        if (stale.isNotEmpty()) {
            stale.forEach { it.delete() }
            changed()
        }
    }

    /** Sign-out: forget every photo on this phone. */
    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
        changed()
    }

    private fun removeCached(recipeId: String) {
        dir.listFiles { f -> f.name.startsWith("$recipeId-") && f.name != localFile(recipeId).name }
            ?.forEach { it.delete() }
    }

    private fun changed() {
        _version.value += 1
    }

    companion object {
        /** Long side of a saved photo, in pixels: sharp on a tablet, small enough to upload quickly. */
        const val MAX_SIDE = 1600
        private const val JPEG_QUALITY = 85

        /** Long side of a page photo sent to Claude to read: the most it looks at without shrinking it. */
        private const val READ_SIDE = 1568
        private const val READ_QUALITY = 82

        /**
         * Reads a picture, turned the right way up and shrunk to at most [maxSide] pixels on its long
         * side. Blocks: call it off the main thread.
         */
        fun loadUpright(context: Context, uri: Uri, maxSide: Int): Bitmap {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                throw IllegalArgumentException("That isn't a picture this phone can read.")
            }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: throw IllegalArgumentException("That picture couldn't be opened.")

            val rotation = runCatching {
                resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees() } ?: 0
            }.getOrDefault(0)
            val scale = minOf(1f, maxSide.toFloat() / maxOf(decoded.width, decoded.height))
            val matrix = Matrix().apply {
                if (scale < 1f) postScale(scale, scale)
                if (rotation != 0) postRotate(rotation.toFloat())
            }
            if (matrix.isIdentity) return decoded
            val turned = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (turned !== decoded) decoded.recycle()
            return turned
        }

        /** A page photo as base64 JPEG, sized for Claude to read. Blocks: call it off the main thread. */
        fun encodeForReading(context: Context, uri: Uri): String {
            val bitmap = loadUpright(context, uri, READ_SIDE)
            val out = java.io.ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, READ_QUALITY, out)
            bitmap.recycle()
            return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
        }

        private fun ExifInterface.rotationDegrees(): Int = when (
            getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        ) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    }
}
