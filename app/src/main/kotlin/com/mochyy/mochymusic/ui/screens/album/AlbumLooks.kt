// AlbumLooks.kt

package com.mochyy.mochymusic.ui.screens.album

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.mochyy.mochymusic.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

// how someone dressed up an album's page: its title as plain text, in a font of their choosing, or as a picture (a logo).
// kept in a small file of its own beside the app's data, not in the library database, so it never touches the songs

/** how the title is drawn */
@Serializable
enum class TitleMode { DEFAULT, FONT, IMAGE }

/** the lettering a title can be set in */
enum class TitleFont(val label: String) {
    DISPLAY("Display"),
    HEAVY("Heavy"),
    SERIF("Serif"),
    MONO("Mono"),
    SCRIPT("Script"),
    ;

    val family: FontFamily
        get() = when (this) {
            DISPLAY -> FontFamily(Font(R.font.bbh_bartle_regular))
            HEAVY -> com.mochyy.mochymusic.ui.theme.InterFontFamily
            SERIF -> FontFamily.Serif
            MONO -> FontFamily.Monospace
            SCRIPT -> FontFamily.Cursive
        }

    val weight: FontWeight
        get() = when (this) {
            HEAVY -> FontWeight.Black
            SERIF -> FontWeight.Bold
            else -> FontWeight.Normal
        }
}

@Serializable
data class AlbumLook(
    val mode: TitleMode = TitleMode.DEFAULT,
    val font: String = TitleFont.DISPLAY.name,
    /** the picked picture, copied into the app's own folder */
    val imageFile: String? = null,
    /** how big the title is, 1 being its normal size */
    val size: Float = 1f,
) {
    val titleFont: TitleFont get() = TitleFont.entries.firstOrNull { it.name == font } ?: TitleFont.DISPLAY
}

object AlbumLooks {
    private const val FileName = "album_looks.json"
    private const val PicturesFolder = "album_titles"
    /** a picked picture is shrunk to at most this wide, plenty for a title and light on storage */
    private const val MaxPictureWidth = 1200

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val _all = MutableStateFlow<Map<String, AlbumLook>>(emptyMap())
    val all: StateFlow<Map<String, AlbumLook>> = _all.asStateFlow()
    @Volatile private var loaded = false

    /** reads the file once, the first time an album page opens */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val app = context.applicationContext
        scope.launch {
            lock.withLock {
                val stored = runCatching {
                    json.decodeFromString<Map<String, AlbumLook>>(file(app).readText())
                }.getOrNull().orEmpty()
                // anything set before the file was read stays
                _all.update { stored + it }
            }
        }
    }

    /** sets an album's look; null puts it back to normal and deletes its picture */
    fun set(context: Context, albumId: String, look: AlbumLook?) {
        val app = context.applicationContext
        val old = _all.value[albumId]
        _all.update { if (look == null) it - albumId else it + (albumId to look) }
        if (old?.imageFile != null && old.imageFile != look?.imageFile) File(old.imageFile).delete()
        save(app)
    }

    /** copies a picture from the phone into the app's folder, shrunk, and gives back where it went */
    suspend fun keepPicture(context: Context, albumId: String, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val app = context.applicationContext
            val bitmap = decode(app, uri) ?: return@runCatching null
            val scaled = if (bitmap.width > MaxPictureWidth) {
                Bitmap.createScaledBitmap(bitmap, MaxPictureWidth, bitmap.height * MaxPictureWidth / bitmap.width, true)
            } else bitmap
            val folder = File(app.filesDir, PicturesFolder).apply { mkdirs() }
            // a new name each time, so the picture on screen is never served from an old cached copy
            val safeId = albumId.replace(Regex("[^A-Za-z0-9_-]"), "_")
            val out = File(folder, "${safeId}_${System.currentTimeMillis()}.png")
            out.outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
            out.absolutePath
        }.getOrNull()
    }

    private fun decode(context: Context, uri: Uri): Bitmap? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            @Suppress("DEPRECATION")
            android.provider.MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
        }

    private fun save(context: Context) {
        val snapshot = _all.value
        scope.launch {
            lock.withLock {
                runCatching { file(context).writeText(json.encodeToString(snapshot)) }
            }
        }
    }

    private fun file(context: Context) = File(context.filesDir, FileName)
}
