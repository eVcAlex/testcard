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
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

/** Every live stream in one reply, grouped by category, lands exactly as asking category by category does. */
class LiveAllAtOnceTest {
    private val categories = (1..5).map { """{"category_id":"$it","category_name":"UK| Group $it","parent_id":0}""" }

    private fun stream(id: Int, category: Int, name: String) =
        """{"stream_id":$id,"num":$id,"name":"$name","category_id":"$category","epg_channel_id":"c$id.uk","stream_icon":"http://img.example/$id.png","tv_archive":${id % 2},"tv_archive_duration":"3"}"""

    // Category 2 has two qualities of one channel; 9 is a category the panel does not list.
    private val streams = listOf(
        stream(10, 1, "UK| BBC One"), stream(11, 1, "UK| BBC Two"),
        stream(20, 2, "UK| Sky Sports HD"), stream(21, 2, "UK| Sky Sports FHD"), stream(22, 2, "UK| Sky News"),
        stream(30, 3, "UK| Film Four"), stream(40, 4, "UK| Dave"), stream(90, 9, "UK| Orphan"),
    )

    /** A panel that answers every stream at once (or refuses to: 404), and each category on its own. */
    private fun panel(allAtOnce: Boolean, asked: MutableList<String>): XtreamApi {
        val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val request = chain.request()
            val action = request.url.queryParameter("action") ?: ""
            val category = request.url.queryParameter("category_id")
            asked += "$action|${category ?: ""}"
            val (code, body) = when (action) {
                "get_live_categories" -> 200 to categories.joinToString(",", "[", "]")
                "get_live_streams" -> when {
                    category != null -> 200 to streams.filter { it.contains("\"category_id\":\"$category\"") }.joinToString(",", "[", "]")
                    allAtOnce -> 200 to streams.joinToString(",", "[", "]")
                    else -> 404 to "not found"
                }
                else -> 200 to "[]"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody("application/json".toMediaType())).build()
        }).build()
        return XtreamApi(XtreamLogin("http://panel.example", "u", "p"), http)
    }

    private fun imported(allAtOnce: Boolean, asked: MutableList<String>) = runBlocking {
        val db = tempDb()
        db.insertGoldenSources()
        importLive(db, panel(allAtOnce, asked), XTREAM_ID)
        // Everything but when each row was seen, which is the time of each import.
        val queries = mapOf(
            "categories" to "SELECT id, provider_id, raw_name, country, genre, language, service, tags FROM categories ORDER BY rowid",
            "channels" to "SELECT id, category_id, normalised_name, raw_name, country, logo_url, channel_number, catchup_type, catchup_days, tvg_id FROM channels ORDER BY rowid",
            "channel_variants" to "SELECT * FROM channel_variants ORDER BY rowid",
        )
        db.read { c ->
            queries.mapValues { (_, sql) ->
                c.query(sql) { row -> (0 until row.getColumnCount()).joinToString("|") { if (row.isNull(it)) "null" else row.getText(it) } }.joinToString("\n")
            }
        }.also { db.close() }
    }

    @Test
    fun oneReplyMatchesOneACategory() {
        val once = mutableListOf<String>()
        val each = mutableListOf<String>()
        val fromAll = imported(allAtOnce = true, asked = once)
        val fromEach = imported(allAtOnce = false, asked = each)
        for (table in fromAll.keys) assertEquals(fromEach[table], fromAll[table], table)
        // One request for the streams, not one a category.
        assertEquals(listOf("get_live_categories|", "get_live_streams|"), once)
        assertTrue(each.count { it.startsWith("get_live_streams|") && !it.endsWith("|") } == 5)
    }
}
