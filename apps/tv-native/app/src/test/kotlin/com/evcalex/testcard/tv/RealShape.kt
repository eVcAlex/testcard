package com.evcalex.testcard.tv

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The size and shape of a real provider's catalogue, as counted on one (names made up, nothing of the provider's own):
 * live: 96 categories, 8,830 streams, the largest category 1,006, at most 6 streams to a name (268 names shared), a
 * quarter with a guide id, 202 with catch-up. Films: 38 categories, 33,963, the largest 3,992. Series: 18 categories,
 * 18,389, the largest 4,519.
 */
object RealShape {
    private val countries = listOf("UK", "US", "IE", "CA", "FR", "DE", "ES", "IT", "NL", "PT", "PL", "IN")
    private val genres = listOf("Entertainment", "Sports", "News", "Movies", "Kids", "Documentary", "Music", "Lifestyle")

    /** `count` sizes summing to `total`, the first `largest`, the rest falling off the way a real list does (a long tail of small ones). */
    fun sizes(count: Int, total: Int, largest: Int): List<Int> {
        val weights = (1 until count).map { 1.0 / Math.sqrt(it.toDouble()) }
        val rest = total - largest
        val raw = weights.map { (it / weights.sum() * rest).toInt().coerceAtLeast(1) }.toMutableList()
        raw[0] += rest - raw.sum()
        return listOf(largest) + raw
    }

    fun addTo(xtream: MutableMap<String, JsonElement>) {
        val live = sizes(96, 8_830, 1_006)
        var stream = 500_000
        var family = 0
        xtream["get_live_categories|"] = JsonArray(live.indices.map { c ->
            buildJsonObject { put("category_id", "${1000 + c}"); put("category_name", "${countries[c % countries.size]}| ${genres[c / countries.size % genres.size]}${if (c >= 96 / 2) " ${c / 8}" else ""}"); put("parent_id", 0) }
        })
        for ((c, size) in live.withIndex()) {
            val country = countries[c % countries.size]
            xtream["get_live_streams|${1000 + c}"] = buildJsonArray {
                var i = 0
                while (i < size) {
                    // Most names once; every so often one listed in several qualities, up to 6 (as on the real list).
                    val copies = when { family % 33 == 0 -> 6; family % 7 == 0 -> 2; else -> 1 }.coerceAtMost(size - i)
                    val name = "$country| Channel ${family++}"
                    repeat(copies) { q ->
                        val id = stream++
                        add(buildJsonObject {
                            put("stream_id", id); put("num", id); put("category_id", "${1000 + c}")
                            put("name", if (copies == 1) name else "$name ${listOf("FHD", "HD", "SD", "4K", "HEVC", "RAW")[q]}")
                            put("epg_channel_id", if (id % 4 == 0) "channel$family.$country".lowercase() else "")
                            put("tv_archive", if (id % 44 == 0) 1 else 0); put("tv_archive_duration", if (id % 44 == 0) 3 else 0)
                            put("stream_icon", "http://img.panel.example/logos/$id.png")
                        })
                    }
                    i += copies
                }
            }
        }
        val films = sizes(38, 33_963, 3_992)
        xtream["get_vod_categories|"] = JsonArray(films.indices.map { c -> buildJsonObject { put("category_id", "${2000 + c}"); put("category_name", "EN| ${genres[c % genres.size]} Films${if (c >= genres.size) " $c" else ""}"); put("parent_id", 0) } })
        for ((c, size) in films.withIndex()) xtream["get_vod_streams|${2000 + c}"] = buildJsonArray {
            repeat(size) { i ->
                val id = 600_000 + c * 10_000 + i
                add(buildJsonObject {
                    put("stream_id", id); put("num", i); put("name", "EN| A Film Called Number $id (${1980 + id % 47})"); put("category_id", "${2000 + c}")
                    put("stream_icon", "http://img.panel.example/posters/$id.jpg"); put("rating", "${5 + id % 5}.${id % 10}"); put("container_extension", "mkv")
                })
            }
        }
        val shows = sizes(18, 18_389, 4_519)
        xtream["get_series_categories|"] = JsonArray(shows.indices.map { c -> buildJsonObject { put("category_id", "${3000 + c}"); put("category_name", "EN| ${genres[c % genres.size]} Series${if (c >= genres.size) " $c" else ""}"); put("parent_id", 0) } })
        for ((c, size) in shows.withIndex()) xtream["get_series|${3000 + c}"] = buildJsonArray {
            repeat(size) { i ->
                val id = 800_000 + c * 10_000 + i
                add(buildJsonObject {
                    put("series_id", id); put("num", i); put("name", "EN| A Series Called Number $id"); put("category_id", "${3000 + c}")
                    put("cover", "http://img.panel.example/covers/$id.jpg"); put("rating", "7.${id % 10}"); put("plot", JsonPrimitive("A family drama set over three decades. ".repeat(8)))
                })
            }
        }
    }
}
