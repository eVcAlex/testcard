package com.evcalex.testcard.core

import kotlinx.coroutines.async
import com.evcalex.testcard.core.db.one
import com.evcalex.testcard.core.db.query
import com.evcalex.testcard.core.importing.importLive
import com.evcalex.testcard.core.importing.importSeries
import com.evcalex.testcard.core.importing.importVod
import com.evcalex.testcard.core.importing.loadCatalogueSource
import com.evcalex.testcard.core.sync.XtreamLogin
import com.evcalex.testcard.core.xtream.XtreamApi
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Refreshing a very large source must fit in a TV's memory (run by `gradle :core:heapLimitTest`, 192MB). Real providers list a
 * station once per quality, so thousands of streams can share one name and group into one channel with thousands of variants;
 * the refresh used to join all of a channel's stored variants into one string, per channel, and ran out of memory on the Stick.
 */
@Tag("heap")
class ImportHeapTest {
    /** A provider of `categories` categories, one of which lists `huge` streams under a handful of names. Built as it is asked, never held whole. */
    private fun provider(categories: Int, perCategory: Int, huge: Int): XtreamApi {
        val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val request = chain.request()
            val action = request.url.queryParameter("action")
            val category = request.url.queryParameter("category_id")?.toIntOrNull()
            val body = when (action) {
                "get_live_categories" -> (0 until categories).joinToString(",", "[", "]") { """{"category_id":"$it","category_name":"UK| Group $it","parent_id":0}""" }
                // Asked for every stream at once, this panel sends nothing, so the import goes category by category.
                "get_live_streams" -> if (category == null) "[]" else {
                    val count = if (category == 0) huge else perCategory
                    // In the huge category, 20 names, each listed hundreds of times (different stream ids): 20 channels of hundreds of variants.
                    (0 until count).joinToString(",", "[", "]") { i ->
                        val name = if (category == 0) "UK| Sky Sports ${i % 20}" else "UK| Channel ${category}-$i"
                        """{"stream_id":${category!! * 1_000_000 + i},"num":$i,"name":"$name","category_id":"$category","tv_archive":0}"""
                    }
                }
                else -> "[]"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody("application/json".toMediaType())).build()
        }).build()
        return XtreamApi(XtreamLogin("http://panel.example", "u", "p"), http)
    }

    /**
     * Category sizes totalling `total`, the first `largest` and the rest shared out: the shape of a real provider's films
     * (38 categories, 33,963 films, the largest 3,992) and series (18 categories, 18,389 series, the largest 4,519).
     */
    private fun sizes(categories: Int, total: Int, largest: Int): List<Int> {
        val rest = total - largest
        return listOf(largest) + (1 until categories).map { i -> rest / (categories - 1) + if (i <= rest % (categories - 1)) 1 else 0 }
    }

    /** Films and series as a real panel lists them, with the fields it sends (about 300 bytes a film, 700 a series, as measured). */
    private fun vodProvider(movieSizes: List<Int>, seriesSizes: List<Int>): XtreamApi {
        val plot = "A family drama set over three decades. ".repeat(10)
        val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val request = chain.request()
            val category = request.url.queryParameter("category_id")?.toIntOrNull()
            val body = when (request.url.queryParameter("action")) {
                "get_vod_categories" -> movieSizes.indices.joinToString(",", "[", "]") { """{"category_id":"$it","category_name":"EN| Films $it","parent_id":0}""" }
                "get_series_categories" -> seriesSizes.indices.joinToString(",", "[", "]") { """{"category_id":"$it","category_name":"EN| Series $it","parent_id":0}""" }
                "get_vod_streams" -> (0 until movieSizes[category!!]).joinToString(",", "[", "]") { i ->
                    val id = category * 100_000 + i
                    """{"num":$i,"name":"EN| A Film Called Number $id (2019)","stream_type":"movie","stream_id":$id,"stream_icon":"http://img.panel.example/images/posters/$id-a8f3c2.jpg","rating":"6.4","rating_5based":3.2,"added":"1700000000","is_adult":0,"category_id":"$category","category_ids":[$category],"container_extension":"mkv","custom_sid":"","direct_source":""}"""
                }
                "get_series" -> (0 until seriesSizes[category!!]).joinToString(",", "[", "]") { i ->
                    val id = category * 100_000 + i
                    """{"num":$i,"name":"EN| A Series Called Number $id","series_id":$id,"cover":"http://img.panel.example/images/covers/$id-b71e.jpg","plot":"$plot","cast":"Actor One, Actor Two, Actor Three, Actor Four","director":"A Director","genre":"Drama / Crime","releaseDate":"2019-03-01","last_modified":"1700000000","rating":"7.1","rating_5based":3.6,"backdrop_path":["http://img.panel.example/images/backdrops/$id.jpg"],"youtube_trailer":"","episode_run_time":"45","category_id":"$category","category_ids":[$category]}"""
                }
                else -> "[]"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody("application/json".toMediaType())).build()
        }).build()
        return XtreamApi(XtreamLogin("http://panel.example", "u", "p"), http)
    }

    @Test
    fun aRealSizedFilmAndSeriesCatalogueImportsAndRefreshesWithinATvsMemory() = runBlocking {
        val db = tempDb()
        db.insertGoldenSources()
        val source = db.read { it.loadCatalogueSource(XTREAM_ID) }!!
        val api = vodProvider(sizes(38, 33_963, 3_992), sizes(18, 18_389, 4_519))
        // At the same time, as a refresh fetches them.
        repeat(2) {
            kotlinx.coroutines.coroutineScope {
                val films = async { importVod(db, api, source).count }
                val shows = async { importSeries(db, api, source).count }
                assertEquals(33_963, films.await())
                assertEquals(18_389, shows.await())
            }
        }
        assertEquals(33_963L, db.read { it.one("SELECT COUNT(*) FROM movies WHERE source_id = ?", XTREAM_ID) { r -> r.getLong(0) } })
    }

    @Test
    fun aVeryLargeSourceImportsAndRefreshesWithinATvsMemory() = runBlocking {
        val db = tempDb()
        db.insertGoldenSources()
        val api = provider(categories = 40, perCategory = 1_000, huge = 30_000)
        val first = importLive(db, api, XTREAM_ID)
        val again = importLive(db, api, XTREAM_ID)
        assertEquals(first.channels, again.channels)
        // 39 ordinary categories of 1,000 channels, and the huge category's 30,000 streams grouped into its 20 channels.
        assertEquals(39 * 1_000 + 20, first.channels)
        assertEquals(30_000 + 39 * 1_000, first.variants)
    }
}
