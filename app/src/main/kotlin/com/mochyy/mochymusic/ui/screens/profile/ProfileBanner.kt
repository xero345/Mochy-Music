// a banner of your own behind the id card on the profile page: a picture, or a gif or animated webp that keeps moving

package com.mochyy.mochymusic.ui.screens.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.edit
import coil3.compose.AsyncImage
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.constants.ProfileBannerKey
import com.mochyy.mochymusic.ui.component.RemoteFocus
import com.mochyy.mochymusic.ui.screens.setup.onboarding.Onb
import com.mochyy.mochymusic.ui.screens.setup.onboarding.OnbButton
import com.mochyy.mochymusic.ui.screens.setup.onboarding.OnbButtonStyle
import com.mochyy.mochymusic.ui.theme.RoundedCornerShape
import com.mochyy.mochymusic.utils.dataStore
import com.mochyy.mochymusic.utils.rememberPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File

object ProfileBanner {
    const val Prefix = "profile_banner_"
    /** a moving banner is kept as it is, so it has to stay small enough to play smoothly */
    const val MaxMovingBytes = 10L * 1024 * 1024
    /** a still picture is shrunk anyway, this only keeps huge files from stalling the phone while they're read */
    const val MaxStillBytes = 25L * 1024 * 1024
    /** a still banner is saved at most this wide */
    private const val MaxStillWidth = 1600

    /** where the banner was saved, null when the file was too big (or couldn't be read) */
    fun keep(context: Context, uri: Uri): String? = runCatching {
        val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        val moving = AvatarLoop.movingType(context, uri, MaxMovingBytes)
        val stamp = System.currentTimeMillis()
        if (moving != null) {
            val file = File(context.filesDir, "$Prefix$stamp.$moving")
            context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
            return@runCatching file.absolutePath
        }
        if (size > MaxStillBytes) return@runCatching null
        // a still: shrunk to a sensible size, a png keeps its see-through parts
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MaxStillWidth) sample *= 2
        val decoded = context.contentResolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return@runCatching null
        val scaled = if (decoded.width > MaxStillWidth) {
            Bitmap.createScaledBitmap(decoded, MaxStillWidth, (decoded.height * MaxStillWidth.toFloat() / decoded.width).toInt().coerceAtLeast(1), true)
        } else decoded
        val png = scaled.hasAlpha()
        val file = File(context.filesDir, "$Prefix$stamp.${if (png) "png" else "jpg"}")
        file.outputStream().use { scaled.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it) }
        file.absolutePath
    }.onFailure { Timber.w(it, "Couldn't keep the profile banner") }.getOrNull()

    /** sets (or with null removes) the banner, deleting the old file */
    suspend fun set(context: Context, path: String?) {
        var old: String? = null
        context.dataStore.edit { prefs ->
            old = prefs[ProfileBannerKey]
            if (path == null) prefs.remove(ProfileBannerKey) else prefs[ProfileBannerKey] = path
        }
        old?.takeIf { it != path }?.let { File(it) }?.takeIf { it.parentFile == context.filesDir && it.name.startsWith(Prefix) }?.delete()
    }
}

/** the banner part of edit profile: a wide preview to tap, and remove once there is one */
@Composable
internal fun ProfileBannerPicker() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val banner by rememberPreference(ProfileBannerKey, "")
    var saving by remember { mutableStateOf(false) }
    val tooBig = stringResource(R.string.profile_banner_too_big)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked == null) return@rememberLauncherForActivityResult
        saving = true
        scope.launch {
            val path = withContext(Dispatchers.IO) { ProfileBanner.keep(context.applicationContext, picked) }
            if (path == null) Toast.makeText(context, tooBig, Toast.LENGTH_LONG).show()
            else ProfileBanner.set(context.applicationContext, path)
            saving = false
        }
    }
    Column {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 7f)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF4F4F4F))
                .clickable(indication = RemoteFocus, interactionSource = null, enabled = !saving) {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
        ) {
            if (banner.isNotBlank()) {
                AsyncImage(
                    model = File(banner),
                    contentDescription = stringResource(R.string.profile_banner_label),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    painterResource(R.drawable.add),
                    contentDescription = stringResource(R.string.profile_banner_label),
                    tint = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.size(34.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.profile_banner_hint), color = Onb.Faint, fontSize = 12.sp)
        if (banner.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            OnbButton(
                stringResource(R.string.profile_banner_remove),
                onClick = { scope.launch { ProfileBanner.set(context.applicationContext, null) } },
                style = OnbButtonStyle.Secondary,
            )
        }
    }
}
