package com.motarjama.cinema.browser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

data class TranslationState(
    val cues: List<SubtitleCue> = emptyList(),
    val readyChunks: Int = 0,
    val totalChunks: Int = 0,
    val translatedUpToMs: Long = 0L,
    val isTranslating: Boolean = false,
    val activeModel: String = "",
    val errorText: String? = null,
    val modeLabel: String = ""
) {
    fun findCueAt(positionMs: Long, offsetMs: Long = 0L): String {
        val target = (positionMs - offsetMs).coerceAtLeast(0L)
        if (cues.isEmpty()) return ""
        // Fast scan from end? Use binary search on startMs
        var lo = 0
        var hi = cues.lastIndex
        var candidate = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= target) {
                candidate = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (candidate >= 0) {
            val c = cues[candidate]
            if (target in c.startMs..c.endMs) return c.text
            if (candidate > 0) {
                val prev = cues[candidate - 1]
                if (target in prev.startMs..prev.endMs) return prev.text
            }
        }
        return ""
    }
}

class ParallelSubtitleEngine(
    private val cacheDir: File,
    private val translator: GeminiSubtitleTranslator = GeminiSubtitleTranslator(),
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    private val _state = MutableStateFlow(TranslationState())
    val state: StateFlow<TranslationState> = _state.asStateFlow()

    private val cuesMutex = Mutex()
    private val allCues = mutableListOf<SubtitleCue>()
    private var activeJob: Job? = null

    fun start(
        scope: CoroutineScope,
        apiKey: String,
        mediaUrl: String,
        subtitleUrl: String?,
        referer: String?,
        knownDurationMs: Long = 0L
    ) {
        stop()
        allCues.clear()
        _state.value = TranslationState(
            isTranslating = true,
            modeLabel = if (!subtitleUrl.isNullOrBlank()) "ملف ترجمة" else if (isHls(mediaUrl)) "HLS" else "MP4"
        )

        if (apiKey.isBlank()) {
            _state.value = TranslationState(
                isTranslating = false,
                errorText = "أضف مفتاح Gemini API من الصفحة الرئيسية أولاً"
            )
            return
        }

        activeJob = scope.launch(Dispatchers.IO) {
            try {
                if (!subtitleUrl.isNullOrBlank()) {
                    val ok = runSubtitleFastPath(apiKey, subtitleUrl, referer)
                    if (ok) return@launch
                }
                if (isHls(mediaUrl)) {
                    runHlsParallelPath(apiKey, mediaUrl, referer)
                } else {
                    runMp4ParallelPath(apiKey, mediaUrl, referer, knownDurationMs)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isTranslating = false,
                        errorText = t.message ?: "تعذّرت ترجمة الفيديو"
                    )
                }
            }
        }
    }

    fun stop() {
        activeJob?.cancel()
        activeJob = null
    }

    private suspend fun runSubtitleFastPath(
        apiKey: String,
        subtitleUrl: String,
        referer: String?
    ): Boolean {
        val raw = fetchText(subtitleUrl, referer) ?: return false
        val parsed = SubtitleParser.parseAuto(raw)
        if (parsed.isEmpty()) return false

        val batches = parsed.chunked(35)
        _state.update {
            it.copy(
                totalChunks = batches.size,
                readyChunks = 0,
                isTranslating = true,
                modeLabel = "VTT/SRT"
            )
        }

        val semaphore = Semaphore(PARALLEL_LIMIT)
        coroutineScope {
            batches.mapIndexed { idx, batch ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val result = translator.translateCuesBatch(apiKey, batch)
                        val batchEndMs = batch.lastOrNull()?.endMs ?: 0L
                        mergeBatchResult(result.cues, batchEndMs, result.modelUsed, batches.size)
                    }
                }
            }.awaitAll()
        }
        _state.update { it.copy(isTranslating = false) }
        return true
    }

    private suspend fun runHlsParallelPath(
        apiKey: String,
        mediaUrl: String,
        referer: String?
    ) {
        val playlistText = fetchText(mediaUrl, referer)
            ?: throw IllegalStateException("تعذّر تحميل قائمة HLS")

        // If master playlist, select lowest bandwidth variant for fast audio download
        val variantUrl = resolveLowestVariantUrl(mediaUrl, playlistText)
        val segPlaylistUrl = variantUrl ?: mediaUrl
        val segPlaylistText = if (variantUrl != null) {
            fetchText(variantUrl, referer) ?: playlistText
        } else {
            playlistText
        }

        val segments = parseHlsSegments(segPlaylistUrl, segPlaylistText)
        if (segments.isEmpty()) {
            throw IllegalStateException("لا توجد مقاطع صوتية قابلة للترجمة في هذا البث")
        }

        val chunks = groupSegmentsIntoChunks(segments, CHUNK_DURATION_MS)
        _state.update {
            it.copy(
                totalChunks = chunks.size,
                readyChunks = 0,
                isTranslating = true,
                modeLabel = "HLS"
            )
        }

        val semaphore = Semaphore(PARALLEL_LIMIT)
        coroutineScope {
            chunks.map { chunk ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val bytes = downloadChunkBytes(chunk.urls, referer)
                        if (bytes.isEmpty()) {
                            markChunkDone(chunk.startMs + chunk.durationMs, "", chunks.size)
                            return@withPermit
                        }
                        val mime = guessMimeType(chunk.urls.first())
                        val res = translator.translateAudioChunk(
                            apiKey = apiKey,
                            audioBytes = bytes,
                            mimeType = mime,
                            chunkStartMs = chunk.startMs,
                            chunkDurationMs = chunk.durationMs
                        )
                        mergeBatchResult(res.cues, chunk.startMs + chunk.durationMs, res.modelUsed, chunks.size)
                    }
                }
            }.awaitAll()
        }
        _state.update { it.copy(isTranslating = false) }
    }

    private suspend fun runMp4ParallelPath(
        apiKey: String,
        mediaUrl: String,
        referer: String?,
        knownDurationMs: Long
    ) {
        val durationMs = if (knownDurationMs > 5_000L) {
            knownDurationMs
        } else {
            Mp4AudioChunkExtractor.probeDurationMs(mediaUrl, referer)
        }

        if (durationMs <= 0L) {
            // Fallback single-pass chunk probe (first 45s) if duration header missing
            _state.update { it.copy(totalChunks = 1, readyChunks = 0, modeLabel = "MP4") }
            val bytes = Mp4AudioChunkExtractor.extractChunk(mediaUrl, referer, 0L, CHUNK_DURATION_MS, cacheDir)
                ?: throw IllegalStateException("تعذّر استخراج الصوت من هذا الفيديو")
            val res = translator.translateAudioChunk(apiKey, bytes, "audio/mp4", 0L, CHUNK_DURATION_MS)
            mergeBatchResult(res.cues, CHUNK_DURATION_MS, res.modelUsed, 1)
            _state.update { it.copy(isTranslating = false) }
            return
        }

        val chunkStarts = mutableListOf<Long>()
        var cursor = 0L
        while (cursor < durationMs) {
            chunkStarts.add(cursor)
            cursor += CHUNK_DURATION_MS
        }

        _state.update {
            it.copy(
                totalChunks = chunkStarts.size,
                readyChunks = 0,
                isTranslating = true,
                modeLabel = "MP4"
            )
        }

        val semaphore = Semaphore(PARALLEL_LIMIT)
        coroutineScope {
            chunkStarts.map { startMs ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val dur = minOf(CHUNK_DURATION_MS, durationMs - startMs)
                        val bytes = Mp4AudioChunkExtractor.extractChunk(mediaUrl, referer, startMs, dur, cacheDir)
                        if (bytes == null || bytes.isEmpty()) {
                            markChunkDone(startMs + dur, "", chunkStarts.size)
                            return@withPermit
                        }
                        val res = translator.translateAudioChunk(
                            apiKey = apiKey,
                            audioBytes = bytes,
                            mimeType = "audio/mp4",
                            chunkStartMs = startMs,
                            chunkDurationMs = dur
                        )
                        mergeBatchResult(res.cues, startMs + dur, res.modelUsed, chunkStarts.size)
                    }
                }
            }.awaitAll()
        }
        _state.update { it.copy(isTranslating = false) }
    }

    private suspend fun mergeBatchResult(
        newCues: List<SubtitleCue>,
        chunkEndMs: Long,
        modelUsed: String,
        totalChunks: Int
    ) {
        cuesMutex.withLock {
            allCues.addAll(newCues)
            val sorted = allCues.sortedBy { it.startMs }
            val readyNow = _state.value.readyChunks + 1
            val furthestMs = maxOf(_state.value.translatedUpToMs, chunkEndMs)
            _state.update {
                it.copy(
                    cues = sorted,
                    readyChunks = readyNow,
                    totalChunks = totalChunks,
                    translatedUpToMs = furthestMs,
                    activeModel = modelUsed.ifBlank { it.activeModel },
                    errorText = null
                )
            }
        }
    }

    private suspend fun markChunkDone(chunkEndMs: Long, modelUsed: String, totalChunks: Int) {
        cuesMutex.withLock {
            val readyNow = _state.value.readyChunks + 1
            val furthestMs = maxOf(_state.value.translatedUpToMs, chunkEndMs)
            _state.update {
                it.copy(
                    readyChunks = readyNow,
                    totalChunks = totalChunks,
                    translatedUpToMs = furthestMs,
                    activeModel = modelUsed.ifBlank { it.activeModel }
                )
            }
        }
    }

    private fun fetchText(url: String, referer: String?): String? = runCatching {
        val req = Request.Builder().url(url).apply {
            header("User-Agent", USER_AGENT)
            if (!referer.isNullOrBlank()) header("Referer", referer)
        }.build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }.getOrNull()

    private fun downloadChunkBytes(urls: List<String>, referer: String?): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (u in urls) {
            runCatching {
                val req = Request.Builder().url(u).apply {
                    header("User-Agent", USER_AGENT)
                    if (!referer.isNullOrBlank()) header("Referer", referer)
                }.build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val b = resp.body?.bytes()
                        if (b != null) out.write(b)
                    }
                }
            }
        }
        return out.toByteArray()
    }

    private data class HlsSegment(val url: String, val durationMs: Long)
    private data class HlsChunk(val urls: List<String>, val startMs: Long, val durationMs: Long)

    private fun resolveLowestVariantUrl(baseUrl: String, playlist: String): String? {
        if (!playlist.contains("#EXT-X-STREAM-INF")) return null
        val lines = playlist.lines()
        var bestBandwidth = Int.MAX_VALUE
        var bestUrl: String? = null
        var pendingBw: Int? = null
        for (raw in lines) {
            val line = raw.trim()
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                val bwMatch = Regex("""BANDWIDTH=(\d+)""").find(line)
                pendingBw = bwMatch?.groupValues?.get(1)?.toIntOrNull() ?: 999_999_999
            } else if (pendingBw != null && line.isNotEmpty() && !line.startsWith("#")) {
                if (pendingBw < bestBandwidth) {
                    bestBandwidth = pendingBw
                    bestUrl = resolveUrl(baseUrl, line)
                }
                pendingBw = null
            }
        }
        return bestUrl
    }

    private fun parseHlsSegments(baseUrl: String, playlist: String): List<HlsSegment> {
        val segments = mutableListOf<HlsSegment>()
        var pendingDurMs = 6000L
        for (raw in playlist.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF:") -> {
                    val durSec = line.removePrefix("#EXTINF:").substringBefore(",").trim().toDoubleOrNull()
                    pendingDurMs = ((durSec ?: 6.0) * 1000.0).toLong().coerceAtLeast(1000L)
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    segments.add(HlsSegment(resolveUrl(baseUrl, line), pendingDurMs))
                    pendingDurMs = 6000L
                }
            }
        }
        return segments
    }

    private fun groupSegmentsIntoChunks(segments: List<HlsSegment>, targetMs: Long): List<HlsChunk> {
        val chunks = mutableListOf<HlsChunk>()
        var currentUrls = mutableListOf<String>()
        var chunkStart = 0L
        var chunkDur = 0L
        for (seg in segments) {
            currentUrls.add(seg.url)
            chunkDur += seg.durationMs
            if (chunkDur >= targetMs) {
                chunks.add(HlsChunk(currentUrls, chunkStart, chunkDur))
                chunkStart += chunkDur
                chunkDur = 0L
                currentUrls = mutableListOf()
            }
        }
        if (currentUrls.isNotEmpty()) {
            chunks.add(HlsChunk(currentUrls, chunkStart, chunkDur))
        }
        return chunks
    }

    private fun resolveUrl(base: String, relative: String): String {
        if (relative.startsWith("http://") || relative.startsWith("https://")) return relative
        return runCatching { java.net.URI(base).resolve(relative).toString() }.getOrDefault(relative)
    }

    private fun guessMimeType(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains(".aac") -> "audio/aac"
            lower.contains(".m4s") || lower.contains(".mp4") || lower.contains(".m4a") -> "audio/mp4"
            else -> "video/mp2t"
        }
    }

    private fun isHls(url: String): Boolean = url.lowercase().contains(".m3u8")

    companion object {
        const val CHUNK_DURATION_MS = 45_000L
        private const val PARALLEL_LIMIT = 3
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }
}
