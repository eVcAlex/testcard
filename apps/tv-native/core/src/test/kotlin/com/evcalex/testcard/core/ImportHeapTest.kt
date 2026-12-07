package com.evcalex.testcard.core

import com.evcalex.testcard.core.db.query
import com.evcalex.testcard.core.importing.importLive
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
                "get_live_streams" -> {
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
