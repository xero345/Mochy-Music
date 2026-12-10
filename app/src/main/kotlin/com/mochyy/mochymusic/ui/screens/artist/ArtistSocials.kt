// ArtistSocials.kt

package com.mochyy.mochymusic.ui.screens.artist

import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.BuildConfig
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.component.detail.TrackTitleStyle
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.userAgent
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

// an artist's official links (instagram, x, tiktok, their website...) from musicbrainz, the free open music database.
// looked up only when someone opens the "Socials" part of the artist menu, then kept for the rest of the session

/** the kinds of link the menu shows, in this order, one of each; [icon] is a brand picture when mochy has one */
internal enum class SocialKind(val label: String, @DrawableRes val icon: Int, val brandPicture: Boolean = false) {
    INSTAGRAM("Instagram", R.drawable.link),
    X("X (Twitter)", R.drawable.link),
    TIKTOK("TikTok", R.drawable.link),
    YOUTUBE("YouTube", R.drawable.provider_youtube_music, brandPicture = true),
    SPOTIFY("Spotify", R.drawable.provider_spotify, brandPicture = true),
    APPLE_MUSIC("Apple Music", R.drawable.provider_apple_music, brandPicture = true),
    TIDAL("Tidal", R.drawable.provider_tidal, brandPicture = true),
    SOUNDCLOUD("SoundCloud", R.drawable.link),
    BANDCAMP("Bandcamp", R.drawable.link),
    FACEBOOK("Facebook", R.drawable.link),
    WEBSITE("Website", R.drawable.globe),
    ;

    companion object {
        /** which kind a link is, from its address, or from musicbrainz calling it the official homepage */
        fun of(url: String, relationType: String): SocialKind? {
            val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
            fun on(vararg domains: String) = domains.any { host == it || host.endsWith(".$it") }
            return when {
                on("instagram.com") -> INSTAGRAM
                on("twitter.com", "x.com") -> X
                on("tiktok.com") -> TIKTOK
                on("youtube.com", "music.youtube.com") -> YOUTUBE
                on("open.spotify.com", "spotify.com") -> SPOTIFY
                on("music.apple.com", "itunes.apple.com") -> APPLE_MUSIC
                on("tidal.com") -> TIDAL
                on("soundcloud.com") -> SOUNDCLOUD
                on("bandcamp.com") -> BANDCAMP
                on("facebook.com") -> FACEBOOK
                relationType == "official homepage" -> WEBSITE
                else -> null
            }
        }
    }
}

internal data class ArtistSocial(val kind: SocialKind, val url: String)

/** where a lookup is: still asking, done (maybe with nothing found), or it couldn't reach musicbrainz */
internal sealed interface SocialsLookup {
    data object Loading : SocialsLookup
    data class Done(val links: List<ArtistSocial>) : SocialsLookup
    data object Failed : SocialsLookup
}

internal object ArtistSocials {
    private const val Root = "https://musicbrainz.org/ws/2"
    // musicbrainz asks every app to say who it is, and to ask at most once a second
    private val UserAgent = "Mochy/${BuildConfig.VERSION_NAME} ( https://github.com/realidkroo/mochy-music )"
    private const val GapMs = 1_100L
    /** how sure musicbrainz's search must be that it found the same artist */
    private const val MinScore = 90

    private val json = Json { ignoreUnknownKeys = true }
    private val found = LruCache<String, List<ArtistSocial>>(64)
    // one request at a time, a second apart, however fast people open menus
    private val turn = Mutex()
    private var lastAskAt = 0L

    private val http by lazy {
        HttpClient(OkHttp) {
            engine { preconfigured = com.mochyy.mochymusic.utils.AppProxy.sharedClient }
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 20_000
                socketTimeoutMillis = 20_000
            }
            expectSuccess = false
        }
    }

    /** the artist's links, an empty list when musicbrainz doesn't know them, null when it couldn't be reached */
    suspend fun find(name: String): List<ArtistSocial>? {
        val key = name.trim().lowercase()
        if (key.isEmpty()) return emptyList()
        found.get(key)?.let { return it }
        val links = runCatching { lookUp(name.trim()) }.getOrNull() ?: return null
        found.put(key, links)
        return links
    }

    private val ids = LruCache<String, String>(64)

    /** musicbrainz's id for the artist with exactly this name, or null when there's no sure match */
    suspend fun musicBrainzId(name: String): String? {
        val key = name.trim().lowercase()
        if (key.isEmpty()) return null
        ids.get(key)?.let { return it }
        // the best match, and only if its name really is this one, so a namesake never shows up
        val search = ask("$Root/artist/") {
            parameter("query", "artist:\"${name.trim().replace("\"", "")}\"")
            parameter("limit", "5")
        }
        val artists = search["artists"] as? JsonArray ?: return null
        val match = artists.asSequence()
            .mapNotNull { it as? JsonObject }
            .firstOrNull { artist ->
                val score = (artist["score"] as? JsonPrimitive)?.intOrNull ?: 0
                val artistName = (artist["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                score >= MinScore && artistName.equals(name.trim(), ignoreCase = true)
            } ?: return null
        val id = (match["id"] as? JsonPrimitive)?.contentOrNull ?: return null
        ids.put(key, id)
        return id
    }

    private suspend fun lookUp(name: String): List<ArtistSocial> {
        // 1. find the artist
        val id = musicBrainzId(name) ?: return emptyList()

        // 2. their links
        val artist = ask("$Root/artist/$id") { parameter("inc", "url-rels") }
        val relations = artist["relations"] as? JsonArray ?: return emptyList()
        return relations.asSequence()
            .mapNotNull { it as? JsonObject }
            // a link they stopped using is marked ended
            .filter { (it["ended"] as? JsonPrimitive)?.booleanOrNull != true }
            .mapNotNull { relation ->
                val type = (relation["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val url = ((relation["url"] as? JsonObject)?.get("resource") as? JsonPrimitive)?.contentOrNull
                    ?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return@mapNotNull null
                SocialKind.of(url, type)?.let { ArtistSocial(it, url) }
            }
            .distinctBy { it.kind }
            .sortedBy { it.kind.ordinal }
            .toList()
    }

    private suspend fun ask(url: String, params: io.ktor.client.request.HttpRequestBuilder.() -> Unit): JsonObject = turn.withLock {
        val wait = lastAskAt + GapMs - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        try {
            val response = http.get(url) {
                userAgent(UserAgent)
                header("Accept", "application/json")
                parameter("fmt", "json")
                params()
            }
            check(response.status.value in 200..299) { "MusicBrainz answered ${response.status.value}" }
            json.parseToJsonElement(response.bodyAsText()) as JsonObject
        } finally {
            lastAskAt = System.currentTimeMillis()
        }
    }
}

/**
 * the "Socials" row of the artist menu: a drop down inside the drop down.
 * tapping it unfolds the artist's links under it (looked up the first time), tapping a link opens it
 */
@Composable
internal fun ArtistSocialsMenuItem(artistName: String, onDismiss: () -> Unit) {
    val ink = com.mochyy.mochymusic.ui.theme.LookTheme.ink ?: Color.White
    var open by remember { mutableStateOf(false) }
    var lookup by remember(artistName) { mutableStateOf<SocialsLookup?>(null) }
    // goes up when "couldn't load" is tapped, to ask again
    var retries by remember { mutableStateOf(0) }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "socialsChevron")
    LaunchedEffect(open, artistName, retries) {
        if (!open || lookup is SocialsLookup.Done) return@LaunchedEffect
        lookup = SocialsLookup.Loading
        lookup = ArtistSocials.find(artistName)?.let { SocialsLookup.Done(it) } ?: SocialsLookup.Failed
    }

    DropdownMenuItem(
        text = { Text(text = stringResource(R.string.artist_menu_socials), style = TrackTitleStyle, color = ink) },
        leadingIcon = {
            Icon(painterResource(R.drawable.globe), contentDescription = null, tint = ink.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
        },
        trailingIcon = {
            Icon(painterResource(R.drawable.expand_more), contentDescription = null, tint = ink.copy(alpha = 0.6f), modifier = Modifier.size(20.dp).rotate(turn))
        },
        onClick = { open = !open },
    )
    AnimatedVisibility(
        visible = open,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        Column(Modifier.padding(start = 14.dp)) {
            when (val state = lookup) {
                null, SocialsLookup.Loading -> DropdownMenuItem(
                    text = { Text(stringResource(R.string.artist_socials_loading), style = TrackTitleStyle, color = ink.copy(alpha = 0.6f), fontSize = 13.sp) },
                    leadingIcon = { CircularProgressIndicator(strokeWidth = 2.dp, color = ink.copy(alpha = 0.6f), modifier = Modifier.size(16.dp)) },
                    enabled = false,
                    onClick = {},
                )
                SocialsLookup.Failed -> DropdownMenuItem(
                    text = { Text(stringResource(R.string.artist_socials_failed), style = TrackTitleStyle, color = ink.copy(alpha = 0.7f), fontSize = 13.sp) },
                    // tapping it asks again
                    onClick = { retries++ },
                )
                is SocialsLookup.Done -> if (state.links.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.artist_socials_none), style = TrackTitleStyle, color = ink.copy(alpha = 0.6f), fontSize = 13.sp) },
                        enabled = false,
                        onClick = {},
                    )
                } else {
                    val uri = LocalUriHandler.current
                    state.links.forEach { link ->
                        DropdownMenuItem(
                            text = { Text(link.kind.label, style = TrackTitleStyle, color = ink, fontSize = 14.sp) },
                            leadingIcon = { SocialIcon(link.kind, ink) },
                            onClick = {
                                onDismiss()
                                runCatching { uri.openUri(link.url) }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SocialIcon(kind: SocialKind, ink: Color) {
    if (kind.brandPicture) {
        Image(
            painter = painterResource(kind.icon),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(18.dp).clip(CircleShape),
        )
    } else {
        Icon(painterResource(kind.icon), contentDescription = null, tint = ink.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
    }
}
