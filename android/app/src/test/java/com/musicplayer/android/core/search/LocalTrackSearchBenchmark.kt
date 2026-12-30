package com.musicplayer.android.core.search

import com.musicplayer.android.core.audio.AudioTrack
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Locale
import kotlin.math.ceil

/**
 * Run this JVM main with <unpacked music-search-benchmark-5x directory> dev|holdout.
 * Same synthetic metadata projection and eligible categories as desktop/tests/localSearch.bench.mjs.
 * No API calls or player initialization. Only the projected title, artist and opaque ID affect search.
 */
object LocalTrackSearchBenchmark {
    private val categories = setOf("exact", "typo", "layout", "translit", "unicode", "local")
    private fun JsonObject.field(key: String) = getValue(key).jsonPrimitive.content

    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        require(args.size == 2 && args[1] in setOf("dev", "holdout"))
        val split = args[1]
        fun read(name: String) = File(args[0], "${name}_$split.jsonl").useLines { lines ->
            lines.filter(String::isNotBlank).map { Json.parseToJsonElement(it).jsonObject }.toList()
        }

        val catalog = read("catalog")
        require(catalog.all { it.field("is_synthetic") == "true" })
        val tracks = catalog.filter {
            it.field("resource_type") == "track" && it.field("playable") == "true" &&
                it.field("availability") == "available"
        }.associate { row ->
            row.field("item_id") to AudioTrack(
                id = row.field("opaque_id"), title = row.field("title"), artist = row.field("artist"),
                audioUrl = "", isLocal = true, durationMs = row.field("duration_seconds").toLong() * 1000L
            )
        }
        val localIds = catalog.filter { it.field("source") == "local" }.mapTo(hashSetOf()) { it.field("item_id") }
        val all = tracks.values.toList()
        val local = tracks.filterKeys { it in localIds }.values.toList()
        val allIndex = LocalTrackSearch()
        val localIndex = LocalTrackSearch()
        val queries = read("queries")
        val durations = mutableListOf<Long>()
        val results = queries.filter { it.field("category") in categories }.map { row ->
            require(row.field("sources_are_mocks") == "true")
            val localOnly = row.getValue("filters").jsonObject["availability_scope"]?.jsonPrimitive?.content == "local_only"
            val query = row.field("query")
            val start = System.nanoTime()
            val found = if (localOnly) localIndex.search(local, query) else allIndex.search(all, query)
            val ids = found.take(50).map { it.id }
            durations += System.nanoTime() - start

            val candidates = row.getValue("candidate_ids").jsonArray.mapNotNull {
                val id = it.jsonPrimitive.content
                if (localOnly && id !in localIds) null else tracks[id]
            }
            val first = LocalTrackSearch().search(candidates, query).firstOrNull()?.id
            Triple(row, ids, first)
        }

        // Labels are read after retrieval. A missing target fails the run instead of shrinking the denominator.
        val labels = read("qrels").associateBy { it.field("query_id") }
        val summary = results.map { (row, ids, first) ->
            val label = labels.getValue(row.field("query_id"))
            val target = label.getValue("grade3_item_ids").jsonArray.single().jsonPrimitive.content
            val id = tracks.getValue(target).id
            Triple(row.field("category"), ids.indexOf(id) + 1, first == id)
        }
        durations.sort()
        val p95 = durations[ceil(.95 * durations.size).toInt() - 1] / 1_000_000.0
        println("$split queries=${queries.size} tracks=${all.size} p95Ms=$p95 (includes cold queries)")
        println("category n rankHit1 hit1 hit5 recall50 mrr10")
        for (category in categories + "total") {
            val rows = summary.filter { category == "total" || it.first == category }
            val ranks = rows.map { it.second }
            val mrr = ranks.sumOf { if (it in 1..10) 1.0 / it else 0.0 } / rows.size
            println(listOf(category, rows.size, rows.count { it.third }, ranks.count { it == 1 },
                ranks.count { it in 1..5 }, ranks.count { it in 1..50 }, String.format(Locale.ROOT, "%.4f", mrr)
            ).joinToString(" "))
        }
    }
}
