// SongRatings.kt

package com.mochyy.mochymusic.ui.screens.album

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
import kotlinx.serialization.json.Json
import java.io.File

// 0 to 5 stars per song, kept in a small file of its own (not the library database), so rating never touches the songs

object SongRatings {
    private const val FileName = "song_ratings.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val _all = MutableStateFlow<Map<String, Int>>(emptyMap())
    val all: StateFlow<Map<String, Int>> = _all.asStateFlow()
    @Volatile private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val app = context.applicationContext
        scope.launch {
            lock.withLock {
                val stored = runCatching { json.decodeFromString<Map<String, Int>>(file(app).readText()) }.getOrNull().orEmpty()
                _all.update { stored + it }
            }
        }
    }

    /** 0 clears the song's rating */
    fun rate(context: Context, songId: String, stars: Int) {
        val app = context.applicationContext
        _all.update { if (stars <= 0) it - songId else it + (songId to stars.coerceIn(1, 5)) }
        val snapshot = _all.value
        scope.launch {
            lock.withLock { runCatching { file(app).writeText(json.encodeToString(snapshot)) } }
        }
    }

    private fun file(context: Context) = File(context.filesDir, FileName)
}

/** five small stars: tap one to rate up to it, tap the same one again to clear */
@Composable
fun StarRating(songId: String, stars: Int, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val haptics = LocalHapticFeedback.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .padding(end = 2.dp)
            .semantics { contentDescription = "$stars of 5 stars" },
    ) {
        for (i in 1..5) {
            val lit = i <= stars
            Icon(
                painter = painterResource(R.drawable.star),
                contentDescription = null,
                tint = if (lit) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.22f),
                modifier = Modifier
                    .size(15.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        SongRatings.rate(context, songId, if (stars == i) 0 else i)
                    },
            )
        }
    }
}
