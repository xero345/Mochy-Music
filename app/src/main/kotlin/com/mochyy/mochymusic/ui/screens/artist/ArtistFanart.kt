// an artist's logo and background from fanart.tv, used only when apple music has none and only with the person's own free key (settings → integrations → fanart.tv)

package com.mochyy.mochymusic.ui.screens.artist

import android.util.LruCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** what fanart.tv has for an artist: their name drawn as a transparent logo, and a wide photo */
data class FanartArt(val logoUrl: String?, val logoAspect: Float, val backgroundUrl: String?)

object ArtistFanart {
    private const val Root = "https://webservice.fanart.tv/v3/music"
    // fanart.tv's logos are made at these sizes: hd 800×310, the older ones 400×155, both the same shape
    private const val LogoAspect = 800f / 310f
    private val Nothing = FanartArt(null, LogoAspect, null)

    private val json = Json { ignoreUnknownKeys = true }
    private val found = LruCache<String, FanartArt>(64)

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

    /** the artist's art, or null when there's no key, no sure match, or fanart.tv couldn't be reached */
    suspend fun find(name: String, apiKey: String): FanartArt? {
        val key = apiKey.trim()
        if (key.isEmpty() || name.isBlank()) return null
        val cacheKey = name.trim().lowercase()
        found.get(cacheKey)?.let { return it.takeIf { art -> art != Nothing } }
        val art = runCatching { lookUp(name, key) }.getOrNull() ?: return null
        found.put(cacheKey, art)
        return art.takeIf { it != Nothing }
    }

    private suspend fun lookUp(name: String, apiKey: String): FanartArt {
        // fanart.tv files artists under their musicbrainz id, the same sure match the socials menu uses
        val id = ArtistSocials.musicBrainzId(name) ?: return Nothing
        val response = http.get("$Root/$id") { parameter("api_key", apiKey) }
        // 404 is fanart.tv saying it has nothing for them
        if (response.status.value == 404) return Nothing
        check(response.status.value in 200..299) { "fanart.tv answered ${response.status.value}" }
        val body = json.parseToJsonElement(response.bodyAsText()) as JsonObject
        return FanartArt(
            logoUrl = best(body, "hdmusiclogo") ?: best(body, "musiclogo"),
            logoAspect = LogoAspect,
            backgroundUrl = best(body, "artistbackground"),
        )
    }

    // the one people liked most, which is nearly always the official one
    private fun best(body: JsonObject, kind: String): String? =
        (body[kind] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .maxByOrNull { (it["likes"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: (it["likes"] as? JsonPrimitive)?.intOrNull ?: 0 }
            ?.let { (it["url"] as? JsonPrimitive)?.contentOrNull }
            ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?.replaceFirst("http://", "https://")
}
