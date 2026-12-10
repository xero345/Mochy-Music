// a profile picture can be a gif or an animated webp: it skips the cropper (cropping would freeze it), is kept with its own file type, and keeps moving everywhere the picture shows

package com.mochyy.mochymusic.ui.screens.profile

import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import java.nio.ByteBuffer

object AvatarLoop {
    // a bigger loop than this would be slow to copy and heavy to keep playing in every corner of the app
    private const val MaxBytes = 15L * 1024 * 1024
    // a profile circle is never big, so the loop's frames are decoded small
    private const val MaxSide = 512
    private const val BannerSide = 1280

    private val LoopName = Regex("""\.(gif|webp)$""", RegexOption.IGNORE_CASE)

    /** "gif" or "webp" when the picture really moves (and isn't too big), else null; read off the file's first bytes */
    fun movingType(context: Context, uri: Uri, maxBytes: Long = MaxBytes): String? = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        if (size > maxBytes) return null
        val head = ByteArray(32)
        val read = context.contentResolver.openInputStream(uri)?.use { it.read(head) } ?: return null
        if (read < 21) return null
        val text = String(head, 0, 16, Charsets.ISO_8859_1)
        when {
            text.startsWith("GIF8") -> "gif"
            // a webp with the extended header and its animation flag set
            text.startsWith("RIFF") && text.substring(8, 16) == "WEBPVP8X" && (head[20].toInt() and 0x02) != 0 -> "webp"
            else -> null
        }
    }.getOrNull()

    /** the file ending a copy of [uri] should get, so a moving picture stays one */
    fun extensionFor(context: Context, uri: Uri): String = movingType(context, uri) ?: "jpg"

    /** plays the profile's own gif or webp files as a loop; everything else is left to coil as before */
    object Factory : Decoder.Factory {
        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
            val file = runCatching { result.source.fileOrNull() }.getOrNull() ?: return null
            val isBanner = file.name.startsWith(ProfileBanner.Prefix)
            val isProfilePicture = isBanner || file.name.startsWith("profile_pic_") || file.parent?.name == "avatars"
            if (!isProfilePicture || !LoopName.containsMatchIn(file.name)) return null
            // a banner spans the screen, so it's decoded sharper than a little circle
            return LoopDecoder(result, if (isBanner) BannerSide else MaxSide)
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private class LoopDecoder(private val result: SourceFetchResult, private val maxSide: Int) : Decoder {
        override suspend fun decode(): DecodeResult {
            val bytes = result.source.source().readByteArray()
            val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                val scale = maxSide.toFloat() / maxOf(info.size.width, info.size.height)
                if (scale < 1f) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            }
            if (drawable is AnimatedImageDrawable) drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
            return DecodeResult(image = drawable.asImage(), isSampled = true)
        }
    }
}
