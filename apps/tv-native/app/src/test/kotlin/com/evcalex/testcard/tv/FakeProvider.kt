package com.evcalex.testcard.tv

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/**
 * An Xtream provider for tests: the world in packages/core/test-vectors/db/provider.json (the same one
 * scripts/tv-fake-provider.mjs serves), plus optional extra live channels to make a source as big as a real one.
 */
class FakeProvider(extraChannels: Int = 0, channelsPerFamily: Int = 1, realShape: Boolean = false, guideFromToday: Boolean = false) : AutoCloseable {
    private val world = Json.parseToJsonElement(File("../../../packages/core/test-vectors/db/provider.json").readText()).jsonObject
    private val xtream = world.getValue("xtream").jsonObject.toMutableMap()
    /** Every request path+query the app made, in order, so a test can ask how many refreshes happened. */
    val requests = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val server = MockWebServer()
    val url: String get() = server.url("/").toString().trimEnd('/')

    /** The guide's programmes moved by whole days so its first day is today (it was written for a fixed date), so a test can reach programmes still to come. */
    private fun movedToToday(guide: String): String {
        val stamp = Regex("""(start|stop)="(\d{14}) \+0000"""")
        val format = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
        val first = stamp.find(guide)?.groupValues?.get(2) ?: return guide
        val days = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDateTime.parse(first, format).toLocalDate(), java.time.LocalDate.now(java.time.ZoneOffset.UTC))
        return stamp.replace(guide) { m -> "${m.groupValues[1]}=\"${java.time.LocalDateTime.parse(m.groupValues[2], format).plusDays(days).format(format)} +0000\"" }
    }

    init {
        if (extraChannels > 0) {
            // One extra category of `extraChannels` streams; every `channelsPerFamily` of them share a name, so they group into one
            // channel with that many quality variants (a real provider lists a station once per quality, and some lists are huge).
            val extra = (0 until extraChannels).map { i ->
                buildJsonObject {
                    put("stream_id", 900000 + i); put("num", i); put("category_id", "99")
                    put("name", "UK| Big Channel ${i / channelsPerFamily} ${if (channelsPerFamily > 1) "v$i" else ""}".trim())
                    put("tv_archive", 0)
                }
            }
            xtream["get_live_streams|99"] = JsonArray(extra)
            val categories = xtream.getValue("get_live_categories|") as JsonArray
            xtream["get_live_categories|"] = JsonArray(categories + buildJsonObject { put("category_id", "99"); put("category_name", "UK| Big"); put("parent_id", 0) })
        }
        if (realShape) RealShape.addTo(xtream)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                requests.add(path)
                val uri = java.net.URI(path)
                val query = (uri.query ?: "").split("&").filter { it.isNotEmpty() }.associate { it.substringBefore("=") to java.net.URLDecoder.decode(it.substringAfter("=", ""), "UTF-8") }
                return when (uri.path) {
                    "/player_api.php" -> {
                        val action = query["action"] ?: ""
                        if (action == "") return json(buildJsonObject {
                            put("user_info", buildJsonObject { put("auth", 1); put("status", "Active"); put("exp_date", "4102444800"); put("max_connections", "2"); put("active_cons", "0"); put("is_trial", "0") })
                        }.toString())
                        val argument = query["category_id"] ?: query["series_id"] ?: query["vod_id"] ?: query["stream_id"] ?: ""
                        xtream["$action|$argument"]?.let { json(it.toString()) } ?: if (action == "get_short_epg") json("""{"epg_listings":[]}""") else MockResponse().setResponseCode(404)
                    }
                    "/main.m3u" -> MockResponse().setBody((world["playlist"] as JsonPrimitive).content)
                    "/xmltv.php" -> MockResponse().setBody((world["guide"] as JsonPrimitive).content.let { if (guideFromToday) movedToToday(it) else it })
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    private fun json(body: String) = MockResponse().setHeader("content-type", "application/json").setBody(body)
    override fun close() = server.shutdown()
}
