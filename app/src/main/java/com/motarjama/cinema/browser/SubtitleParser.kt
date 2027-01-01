package com.motarjama.cinema.browser

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

object SubtitleParser {

    private val timeRangeRegex = Regex(
        """(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})"""
    )
    private val xmlTextTagRegex = Regex(
        """<(?:text|p)\b([^>]*)>([\s\S]*?)</(?:text|p)>""",
        RegexOption.IGNORE_CASE
    )
    private val htmlTagRegex = Regex("""<[^>]+>""")
    private val attrRegex = Regex("""(\w+)\s*=\s*["']([^"']+)["']""")

    fun parseAuto(raw: String): List<SubtitleCue> {
        val trimmed = raw.trim().removePrefix("\uFEFF")
        if (trimmed.isEmpty()) return emptyList()

        return when {
            trimmed.startsWith("{") && trimmed.contains("\"events\"") -> parseYouTubeJson3(trimmed)
            trimmed.startsWith("WEBVTT", ignoreCase = true) || trimmed.contains("-->") -> parseVttOrSrt(trimmed)
            trimmed.startsWith("<") && (trimmed.contains("<text") || trimmed.contains("<p ")) -> parseYouTubeXml(trimmed)
            else -> parseGeminiTimedJson(trimmed)
        }
    }

    fun parseVttOrSrt(raw: String): List<SubtitleCue> {
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n").removePrefix("\uFEFF")
        val lines = normalized.split("\n")
        val cues = mutableListOf<SubtitleCue>()
        var i = 0
        while (i < lines.size) {
            val match = timeRangeRegex.find(lines[i])
            if (match != null) {
                val startMs = parseTimestampGroups(
                    match.groupValues[1], match.groupValues[2],
                    match.groupValues[3], match.groupValues[4]
                )
                val endMs = parseTimestampGroups(
                    match.groupValues[5], match.groupValues[6],
                    match.groupValues[7], match.groupValues[8]
                )
                i++
                val textLines = mutableListOf<String>()
                while (i < lines.size && lines[i].isNotBlank()) {
                    val cleaned = cleanHtmlEntities(htmlTagRegex.replace(lines[i], "").trim())
                    if (cleaned.isNotEmpty()) textLines.add(cleaned)
                    i++
                }
                val text = textLines.joinToString("\n").trim()
                if (text.isNotEmpty() && endMs > startMs) {
                    cues.add(SubtitleCue(startMs, endMs, text))
                }
            } else {
                i++
            }
        }
        return cues.sortedBy { it.startMs }
    }

    fun parseYouTubeJson3(raw: String): List<SubtitleCue> {
        return runCatching {
            val root = JSONObject(raw)
            val events = root.optJSONArray("events") ?: return emptyList()
            val cues = mutableListOf<SubtitleCue>()
            for (i in 0 until events.length()) {
                val event = events.optJSONObject(i) ?: continue
                val segs = event.optJSONArray("segs") ?: continue
                val startMs = event.optLong("tStartMs", -1L)
                if (startMs < 0) continue
                val durMs = event.optLong("dDurationMs", 2500L).coerceAtLeast(300L)
                val sb = StringBuilder()
                for (j in 0 until segs.length()) {
                    sb.append(segs.optJSONObject(j)?.optString("utf8").orEmpty())
                }
                val text = cleanHtmlEntities(sb.toString()).replace("\n", " ").replace(Regex("""\s+"""), " ").trim()
                if (text.isNotEmpty()) {
                    cues.add(SubtitleCue(startMs, startMs + durMs, text))
                }
            }
            cues.sortedBy { it.startMs }
        }.getOrDefault(emptyList())
    }

    fun parseYouTubeXml(raw: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        for (match in xmlTextTagRegex.findAll(raw)) {
            val attrs = attrRegex.findAll(match.groupValues[1])
                .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            val startMs = when {
                attrs.containsKey("t") -> attrs["t"]?.toLongOrNull() ?: -1L
                attrs.containsKey("start") -> attrs["start"]?.toDoubleOrNull()?.let { (it * 1000).toLong() } ?: -1L
                else -> -1L
            }
            if (startMs < 0) continue
            val durMs = when {
                attrs.containsKey("d") -> attrs["d"]?.toLongOrNull() ?: 2500L
                attrs.containsKey("dur") -> attrs["dur"]?.toDoubleOrNull()?.let { (it * 1000).toLong() } ?: 2500L
                else -> 2500L
            }.coerceAtLeast(300L)
            val body = cleanHtmlEntities(htmlTagRegex.replace(match.groupValues[2], ""))
                .replace("\n", " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (body.isNotEmpty()) {
                cues.add(SubtitleCue(startMs, startMs + durMs, body))
            }
        }
        return cues.sortedBy { it.startMs }
    }

    fun parseGeminiTimedJson(raw: String, offsetMs: Long = 0L): List<SubtitleCue> {
        val stripped = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val startIdx = stripped.indexOf('[')
        val endIdx = stripped.lastIndexOf(']')
        if (startIdx < 0 || endIdx <= startIdx) return emptyList()

        return runCatching {
            val array = JSONArray(stripped.substring(startIdx, endIdx + 1))
            val cues = mutableListOf<SubtitleCue>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val startSec = obj.optDouble("start", Double.NaN)
                val endSec = obj.optDouble("end", Double.NaN)
                val text = obj.optString("text", "").trim()
                if (!startSec.isNaN() && !endSec.isNaN() && text.isNotEmpty() && endSec > startSec) {
                    val sMs = offsetMs + (startSec * 1000.0).toLong().coerceAtLeast(0L)
                    val eMs = offsetMs + (endSec * 1000.0).toLong().coerceAtLeast(sMs - offsetMs + 300L)
                    cues.add(SubtitleCue(sMs, eMs, text))
                }
            }
            cues.sortedBy { it.startMs }
        }.getOrDefault(emptyList())
    }

    private fun parseTimestampGroups(hoursRaw: String, minRaw: String, secRaw: String, msRaw: String): Long {
        val h = hoursRaw.trimEnd(':').toLongOrNull() ?: 0L
        val m = minRaw.toLongOrNull() ?: 0L
        val s = secRaw.toLongOrNull() ?: 0L
        val ms = msRaw.toLongOrNull() ?: 0L
        return (((h * 60L) + m) * 60L + s) * 1000L + ms
    }

    private fun cleanHtmlEntities(text: String): String = text
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")

    fun formatTimeMs(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L)) / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }
}
