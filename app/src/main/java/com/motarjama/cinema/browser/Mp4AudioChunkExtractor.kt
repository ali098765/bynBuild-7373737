package com.motarjama.cinema.browser

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

object Mp4AudioChunkExtractor {

    /**
     * Probes the duration of a remote MP4 stream in milliseconds.
     * Returns 0 if unavailable.
     */
    fun probeDurationMs(mediaUrl: String, referer: String? = null): Long {
        val extractor = MediaExtractor()
        return try {
            val headers = buildHeaders(referer)
            extractor.setDataSource(mediaUrl, headers)
            var durationUs = 0L
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    durationUs = maxOf(durationUs, format.getLong(MediaFormat.KEY_DURATION))
                }
            }
            (durationUs / 1000L).coerceAtLeast(0L)
        } catch (_: Throwable) {
            0L
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * Extracts an audio-only .m4a chunk from [mediaUrl] between [startMs] and [startMs + durationMs].
     * Returns null if no audio track exists or extraction fails.
     */
    fun extractChunk(
        mediaUrl: String,
        referer: String?,
        startMs: Long,
        durationMs: Long,
        cacheDir: File
    ): ByteArray? {
        val extractor = MediaExtractor()
        val tempFile = File.createTempFile("chunk_${startMs}_", ".m4a", cacheDir)
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(mediaUrl, buildHeaders(referer))
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) return null

            extractor.selectTrack(audioTrackIndex)
            val startUs = startMs.coerceAtLeast(0L) * 1000L
            val endUs = (startMs + durationMs).coerceAtLeast(startMs + 1000L) * 1000L
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val bufferSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(64 * 1024)
            } else {
                256 * 1024
            }
            val buffer = ByteBuffer.allocate(bufferSize)
            val info = MediaCodec.BufferInfo()
            var baseUs = -1L
            var wroteSamples = false

            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs > endUs) break
                if (sampleTimeUs >= startUs - 500_000L) {
                    if (baseUs < 0L) baseUs = sampleTimeUs
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = (sampleTimeUs - baseUs).coerceAtLeast(0L)
                    info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(muxTrack, buffer, info)
                    wroteSamples = true
                }
                extractor.advance()
            }

            runCatching { muxer.stop() }
            runCatching { muxer.release() }
            muxer = null

            if (!wroteSamples || !tempFile.exists() || tempFile.length() < 512L) {
                null
            } else {
                tempFile.readBytes()
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    private fun buildHeaders(referer: String?): Map<String, String> {
        val map = mutableMapOf(
            "User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        )
        if (!referer.isNullOrBlank()) {
            map["Referer"] = referer
        }
        return map
    }
}
