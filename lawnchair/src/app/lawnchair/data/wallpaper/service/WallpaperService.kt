package app.lawnchair.data.wallpaper.service

import android.app.WallpaperManager
import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.util.AtomicFile
import android.util.Log
import androidx.core.graphics.drawable.toBitmap
import app.lawnchair.data.AppDatabase
import app.lawnchair.data.wallpaper.Wallpaper
import app.lawnchair.util.bitmapToByteArray
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppComponent
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.util.DaggerSingletonObject
import com.android.launcher3.util.SafeCloseable
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@LauncherAppSingleton
class WallpaperService @Inject constructor(
    @ApplicationContext private val context: Context,
) : SafeCloseable {

    val dao = AppDatabase.Companion.INSTANCE.get(context).wallpaperDao()

    private val mutex = Mutex()

    suspend fun saveWallpaper(wallpaperManager: WallpaperManager) {
        try {
            // Live wallpapers have no static bitmap to store for the quick picker.
            if (wallpaperManager.wallpaperInfo != null) {
                return
            }
            val wallpaperDrawable = wallpaperManager.drawable ?: return
            val rawBitmap = (wallpaperDrawable as? BitmapDrawable)?.bitmap
                ?: wallpaperDrawable.toBitmap()
            val maxEdge = 2048
            val currentBitmap = if (rawBitmap.width > maxEdge || rawBitmap.height > maxEdge) {
                val scale = maxEdge.toFloat() / maxOf(rawBitmap.width, rawBitmap.height)
                android.graphics.Bitmap.createScaledBitmap(
                    rawBitmap,
                    (rawBitmap.width * scale).toInt().coerceAtLeast(1),
                    (rawBitmap.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                rawBitmap
            }

            val byteArray = bitmapToByteArray(currentBitmap)
            if (currentBitmap !== rawBitmap) {
                currentBitmap.recycle()
            }

            saveWallpaper(byteArray)
        } catch (e: SecurityException) {
            Log.e("WallpaperService", "Failed to save wallpaper due to security exception", e)
        } catch (e: Throwable) {
            Log.e("WallpaperService", "Failed to save wallpaper", e)
        }
    }

    private fun calculateChecksum(imageData: ByteArray): String {
        return MessageDigest.getInstance("MD5")
            .digest(imageData)
            .joinToString("") { "%02x".format(it) }
    }

    private suspend fun saveWallpaper(imageData: ByteArray) {
        mutex.withLock {
            val timestamp = System.currentTimeMillis()
            val checksum = calculateChecksum(imageData)
            val existingWallpapers = cleanAndDeduplicateLocked(dao.getTopWallpapers())

            val duplicate = existingWallpapers.firstOrNull { it.checksum == checksum }
            if (duplicate != null) {
                if (duplicate.rank != 0) {
                    promoteWallpaperLocked(duplicate, existingWallpapers, timestamp)
                }
                return
            }
            val imagePath = saveImageToAppStorage(imageData, checksum)
            val retained = existingWallpapers.sortedBy { it.rank }.take(3)
            if (existingWallpapers.size >= 4) {
                existingWallpapers.drop(3).forEach { stale ->
                    dao.deleteWallpaper(stale.id)
                    if (stale.imagePath != imagePath) {
                        deleteWallpaperFile(stale.imagePath)
                    }
                }
            }
            retained.forEachIndexed { index, wallpaper ->
                dao.updateWallpaper(wallpaper.id, rank = index + 1, timestamp = wallpaper.timestamp)
            }
            dao.insert(
                Wallpaper(
                    imagePath = imagePath,
                    rank = 0,
                    timestamp = timestamp,
                    checksum = checksum,
                ),
            )
        }
    }

    suspend fun updateWallpaperRank(selectedWallpaper: Wallpaper) {
        mutex.withLock {
            val topWallpapers = cleanAndDeduplicateLocked(dao.getTopWallpapers())
            promoteWallpaperLocked(selectedWallpaper, topWallpapers, System.currentTimeMillis())
        }
    }

    private suspend fun promoteWallpaperLocked(
        selectedWallpaper: Wallpaper,
        topWallpapers: List<Wallpaper>,
        timestamp: Long,
    ) {
        val target = topWallpapers.firstOrNull { it.id == selectedWallpaper.id } ?: return
        dao.updateWallpaper(target.id, rank = 0, timestamp = timestamp)
        var nextRank = 1
        topWallpapers.filter { it.id != target.id }.forEach { wallpaper ->
            dao.updateWallpaper(wallpaper.id, rank = nextRank++, timestamp = wallpaper.timestamp)
        }
    }

    private suspend fun cleanAndDeduplicateLocked(wallpapers: List<Wallpaper>): List<Wallpaper> {
        if (wallpapers.isEmpty()) return emptyList()
        val keptByChecksum = linkedMapOf<String, Wallpaper>()
        val toDelete = mutableListOf<Wallpaper>()
        val ordered = wallpapers.sortedWith(compareBy<Wallpaper> { it.rank }.thenByDescending { it.timestamp })
        for (wallpaper in ordered) {
            val file = File(wallpaper.imagePath)
            if (!file.isFile || file.length() <= 0L) {
                toDelete.add(wallpaper)
                continue
            }
            val key = wallpaper.checksum ?: wallpaper.imagePath
            val existing = keptByChecksum[key]
            if (existing == null) {
                keptByChecksum[key] = wallpaper
            } else {
                toDelete.add(wallpaper)
            }
        }
        val keptPaths = keptByChecksum.values.map { it.imagePath }.toSet()
        for (stale in toDelete) {
            dao.deleteWallpaper(stale.id)
            if (stale.imagePath !in keptPaths) {
                deleteWallpaperFile(stale.imagePath)
            }
        }
        return keptByChecksum.values.toList()
    }

    suspend fun getCleanTopWallpapers(): List<Wallpaper> = mutex.withLock {
        cleanAndDeduplicateLocked(dao.getTopWallpapers())
    }

    fun getTopWallpapers(): List<Wallpaper> = runBlocking {
        getCleanTopWallpapers()
    }

    private fun deleteWallpaperFile(imagePath: String) {
        val file = File(imagePath)
        if (file.exists()) {
            file.delete()
        }
    }

    private fun saveImageToAppStorage(imageData: ByteArray, checksum: String): String {
        val storageDir = File(context.filesDir, "wallpapers")
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }

        val imageFile = File(storageDir, "wallpaper_$checksum.jpg")

        if (!imageFile.exists()) {
            // Write through AtomicFile so a failed write never leaves a partial
            // file under the final checksum name that later saves would reuse.
            val atomicFile = AtomicFile(imageFile)
            val fos = atomicFile.startWrite()
            try {
                fos.write(imageData)
                atomicFile.finishWrite(fos)
            } catch (e: Exception) {
                atomicFile.failWrite(fos)
                throw e
            }
        }

        if (!imageFile.isFile) {
            throw IOException("Failed to publish wallpaper file ${imageFile.name}")
        }

        return imageFile.absolutePath
    }

    override fun close() {
        // Singleton lifetime follows the application process.
    }
    companion object {
        @JvmField
        val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getWallpaperService)
    }
}
