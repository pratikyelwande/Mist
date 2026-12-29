package com.lastwave.app.data.travel

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.lastwave.app.data.generate.GeneratedTrack
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class InternetArchiveTravelProviderTest {

    private lateinit var provider: InternetArchiveTravelProvider
    private val responses = mutableMapOf<String, String>()

    @Before
    fun setUp() {
        responses.clear()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val id = req.url.encodedPath.removePrefix("/metadata/")
                val payload = responses[id]
                if (payload == null) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(payload.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()
        provider = InternetArchiveTravelProvider(client, "https://archive.org")
    }

    @Test
    fun creativeCommonsItem_returnsLosslessAndLossyRenditions() = runTest {
        responses["open_album"] = """
            {
              "metadata": {
                "title": "Open Album",
                "creator": ["Mist Artist"],
                "licenseurl": "https://creativecommons.org/licenses/by/4.0/"
              },
              "files": [
                {"name": "01_song.flac", "size": "24000000", "sha1": "0123456789abcdef0123456789abcdef01234567"},
                {"name": "01_song.mp3", "size": "4000000", "bitrate": "192"},
                {"name": "cover.jpg", "size": "120000"}
              ]
            }
        """.trimIndent()

        val offer = provider.resolveOffer(
            GeneratedTrack(name = "Song", artist = "Mist Artist", url = "https://archive.org/download/open_album/01_song.flac"),
        )
        assertThat(offer).isNotNull()
        assertThat(offer!!.hasMultipleRenditions).isTrue()
        assertThat(offer.hasLossless).isTrue()
        assertThat(offer.pickRendition(TravelQualityPolicy.ORIGINAL_BEST)?.extension).isEqualTo("flac")
        assertThat(offer.pickRendition(TravelQualityPolicy.DATA_SAVER)?.extension).isEqualTo("mp3")
        assertThat(offer.pickRendition(TravelQualityPolicy.ORIGINAL_BEST)?.checksumSpec)
            .isEqualTo("sha1:0123456789abcdef0123456789abcdef01234567")
    }

    @Test
    fun missingOrNonOpenLicense_isRejected() = runTest {
        responses["no_license"] = """
            {
              "metadata": { "title": "Unlicensed Item" },
              "files": [ { "name": "track.mp3", "size": "2048" } ]
            }
        """.trimIndent()
        responses["arr_license"] = """
            {
              "metadata": { "title": "ARR Item", "rights": "All rights reserved" },
              "files": [ { "name": "track.mp3", "size": "2048" } ]
            }
        """.trimIndent()

        assertThat(provider.resolveOffer(GeneratedTrack(name = "A", artist = "B", url = "ia:no_license/track.mp3"))).isNull()
        assertThat(provider.resolveOffer(GeneratedTrack(name = "A", artist = "B", url = "ia:arr_license/track.mp3"))).isNull()
    }

    @Test
    fun nonArchiveHosts_areAlwaysRefused() = runTest {
        val blockedUrls = listOf(
            "https://music.youtube.com/watch?v=abc",
            "https://open.spotify.com/track/123",
            "https://music.apple.com/us/album/123",
            "https://artist.bandcamp.com/track/test",
            "https://example.com/song.mp3",
        )
        for (url in blockedUrls) {
            assertThat(provider.resolveOffer(GeneratedTrack(name = "X", artist = "Y", url = url))).isNull()
        }
    }

    @Test
    fun publicDomainRights_isAccepted() = runTest {
        responses["pd_item"] = """
            {
              "metadata": { "title": "PD Song", "rights": "Public Domain Mark 1.0" },
              "files": [ { "name": "pd_song.mp3", "size": "5000" } ]
            }
        """.trimIndent()
        val offer = provider.resolveOffer(GeneratedTrack(name = "PD Song", artist = "Anon", url = "ia:pd_item"))
        assertThat(offer).isNotNull()
        assertThat(offer!!.hasLossless).isFalse()
    }
}
