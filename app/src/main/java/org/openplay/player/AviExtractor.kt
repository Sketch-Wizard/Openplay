package org.openplay.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import java.io.EOFException

/** Adds the AVI reader in front of the standard Media3 readers. */
class OpenPlayExtractors : ExtractorsFactory {
    private val base = DefaultExtractorsFactory()
    override fun createExtractors(): Array<Extractor> = arrayOf<Extractor>(AviExtractor()) + base.createExtractors()
    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        arrayOf<Extractor>(AviExtractor()) + base.createExtractors(uri, responseHeaders)
}

/**
 * Small AVI reader (experimental). Reads the file index (idx1) so seeking works. Files without an index
 * can be played from the start but not seeked. Audio in MP3 is split into single frames.
 */
class AviExtractor : Extractor {

    private class Stream(val index: Int) {
        var isVideo = false
        var scale = 1L
        var rate = 25L
        var sampleSize = 0L
        var length = 0L
        var track: TrackOutput? = null
        var format: Format? = null
        var mp3 = false
        var sampleRate = 44100
        var avgBytesPerSec = 16000
        var carry = ByteArray(0)
        var mp3Samples = 0L
        var chunkCount = 0L
        var byteCount = 0L
    }

    private companion object {
        const val S_HEADER = 0
        const val S_INDEX = 1
        const val S_SAMPLES = 2
        val MP1_L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        val MP1_L2 = intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384)
        val MP1_L1 = intArrayOf(0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448)
        val MP2_L1 = intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256)
        val MP2_L23 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
    }

    private var out: ExtractorOutput? = null
    private var state = S_HEADER
    private val streams = ArrayList<Stream>()
    private var moviStart = 0L
    private var moviEnd = 0L
    private var durationUs = C.TIME_UNSET
    private var microSecPerFrame = 0L
    private var totalFrames = 0L

    // index (absolute file positions of chunk headers, sorted ascending)
    private var eOff = LongArray(0)
    private var eSize = IntArray(0)
    private var eFlags = ByteArray(0)
    private var eStream = ByteArray(0)
    private var hasIndex = false
    private var kfTimes = LongArray(0)
    private var kfOffsets = LongArray(0)

    override fun sniff(input: ExtractorInput): Boolean {
        return try {
            val b = ByteArray(12)
            input.peekFully(b, 0, 12)
            cc(b, 0) == "RIFF" && cc(b, 8) == "AVI "
        } catch (e: EOFException) { false }
    }

    override fun init(output: ExtractorOutput) { out = output }

    override fun release() {}

    override fun seek(position: Long, timeUs: Long) {
        for (s in streams) { s.chunkCount = 0; s.byteCount = 0; s.carry = ByteArray(0); s.mp3Samples = 0 }
        if (hasIndex) {
            for (i in eOff.indices) {
                if (eOff[i] >= position) break
                val s = streams.getOrNull(eStream[i].toInt()) ?: continue
                s.chunkCount++; s.byteCount += eSize[i]
            }
            for (s in streams) if (s.mp3) s.mp3Samples = s.byteCount * s.sampleRate / maxOf(s.avgBytesPerSec, 1)
        }
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        try {
            when (state) {
                S_HEADER -> {
                    readHeader(input)
                    val len = input.length
                    val idxPos = moviEnd + (moviEnd and 1L)
                    if (len != C.LENGTH_UNSET.toLong() && idxPos + 8 <= len) {
                        state = S_INDEX
                        seekPosition.position = idxPos
                        return Extractor.RESULT_SEEK
                    }
                    finishWithoutIndex()
                    return Extractor.RESULT_CONTINUE
                }
                S_INDEX -> {
                    readIndex(input)
                    state = S_SAMPLES
                    seekPosition.position = moviStart
                    return Extractor.RESULT_SEEK
                }
                else -> return readChunk(input)
            }
        } catch (e: EOFException) {
            return Extractor.RESULT_END_OF_INPUT
        }
    }

    // ---------- header ----------

    private fun readHeader(input: ExtractorInput) {
        val riff = ByteArray(12)
        input.readFully(riff, 0, 12)
        val hdr = ByteArray(8)
        while (true) {
            val listPos = input.position
            if (!input.readFully(hdr, 0, 8, true)) throw ParserException.createForMalformedContainer("AVI: no movi list", null)
            val id = cc(hdr, 0)
            val size = le32(hdr, 4)
            if (id == "LIST") {
                val tb = ByteArray(4)
                input.readFully(tb, 0, 4)
                val type = cc(tb, 0)
                when {
                    type == "hdrl" && size in 4..(4L shl 20) -> {
                        val body = ByteArray((size - 4).toInt())
                        input.readFully(body, 0, body.size)
                        parseHdrl(body)
                        if (size and 1L != 0L) input.skipFully(1)
                    }
                    type == "movi" -> {
                        moviStart = input.position
                        moviEnd = listPos + 8 + size
                        buildTracks()
                        return
                    }
                    else -> skipChunk(input, size - 4)
                }
            } else {
                skipChunk(input, size)
            }
        }
    }

    private fun skipChunk(input: ExtractorInput, size: Long) {
        var n = size + (size and 1L)
        while (n > 0) {
            val step = minOf(n, 1L shl 20).toInt()
            input.skipFully(step)
            n -= step
        }
    }

    private fun parseHdrl(b: ByteArray) {
        var i = 0
        while (i + 8 <= b.size) {
            val id = cc(b, i)
            val size = le32(b, i + 4).toInt()
            val body = i + 8
            if (id == "avih" && body + 20 <= b.size) {
                microSecPerFrame = le32(b, body)
                totalFrames = le32(b, body + 16)
            } else if (id == "LIST" && body + 4 <= b.size && cc(b, body) == "strl") {
                parseStrl(b, body + 4, minOf(body + size, b.size))
            }
            i = body + size + (size and 1)
            if (size < 0) break
        }
    }

    private fun parseStrl(b: ByteArray, from: Int, to: Int) {
        val s = Stream(streams.size)
        var type = ""; var handler = ""
        var i = from
        while (i + 8 <= to) {
            val id = cc(b, i)
            val size = le32(b, i + 4).toInt()
            val body = i + 8
            if (size < 0 || body + size > b.size) break
            if (id == "strh" && size >= 48) {
                type = cc(b, body); handler = cc(b, body + 4)
                s.scale = le32(b, body + 20).coerceAtLeast(1L)
                s.rate = le32(b, body + 24).coerceAtLeast(1L)
                s.length = le32(b, body + 32)
                s.sampleSize = le32(b, body + 44)
            } else if (id == "strf") {
                if (type == "vids" && size >= 40) {
                    s.isVideo = true
                    val w = le32(b, body + 4).toInt()
                    val h = Math.abs(le32(b, body + 8).toInt())
                    var comp = cc(b, body + 16)
                    if (comp.all { it.code == 0 }) comp = handler
                    val mime = videoMime(comp.trim().uppercase())
                    s.format = Format.Builder().setId(s.index.toString()).setContainerMimeType(MimeTypes.VIDEO_AVI)
                        .setSampleMimeType(mime).setWidth(w).setHeight(h)
                        .setFrameRate(s.rate.toFloat() / s.scale.toFloat()).build()
                } else if (type == "auds" && size >= 16) {
                    val tag = le16(b, body)
                    val ch = le16(b, body + 2)
                    val sr = le32(b, body + 4).toInt()
                    s.avgBytesPerSec = le32(b, body + 8).toInt()
                    val bits = le16(b, body + 14)
                    val cb = if (size >= 18) le16(b, body + 16) else 0
                    s.sampleRate = if (sr > 0) sr else 44100
                    val fb = Format.Builder().setId(s.index.toString()).setContainerMimeType(MimeTypes.VIDEO_AVI)
                        .setChannelCount(ch).setSampleRate(s.sampleRate)
                    when (tag) {
                        0x0001 -> fb.setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(
                            when (bits) { 8 -> C.ENCODING_PCM_8BIT; 24 -> C.ENCODING_PCM_24BIT; 32 -> C.ENCODING_PCM_32BIT; else -> C.ENCODING_PCM_16BIT })
                        0x0003 -> fb.setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_FLOAT)
                        0x0050 -> { s.mp3 = true; fb.setSampleMimeType(MimeTypes.AUDIO_MPEG_L2) }
                        0x0055 -> { s.mp3 = true; fb.setSampleMimeType(MimeTypes.AUDIO_MPEG) }
                        0x2000 -> fb.setSampleMimeType(MimeTypes.AUDIO_AC3)
                        0x2001 -> fb.setSampleMimeType(MimeTypes.AUDIO_DTS)
                        0x00FF, 0x1600, 0x706D -> {
                            fb.setSampleMimeType(MimeTypes.AUDIO_AAC)
                            if (cb > 0 && body + 18 + cb <= b.size) fb.setInitializationData(listOf(b.copyOfRange(body + 18, body + 18 + cb)))
                        }
                        else -> fb.setSampleMimeType("audio/x-unknown-" + Integer.toHexString(tag))
                    }
                    s.format = fb.build()
                }
            }
            i = body + size + (size and 1)
        }
        streams += s
    }

    private fun videoMime(c: String): String = when (c) {
        "H264", "X264", "AVC1", "DAVC", "V264" -> MimeTypes.VIDEO_H264
        "HEVC", "H265", "HEV1", "X265" -> MimeTypes.VIDEO_H265
        "XVID", "DIVX", "DX50", "FMP4", "MP4V", "MP4S", "M4S2", "3IV2", "DXGM", "RMP4" -> MimeTypes.VIDEO_MP4V
        "VP80" -> MimeTypes.VIDEO_VP8
        "VP90" -> MimeTypes.VIDEO_VP9
        "MPG1", "MPEG", "PIM1" -> MimeTypes.VIDEO_MPEG
        "MPG2", "MP2V" -> MimeTypes.VIDEO_MPEG2
        else -> "video/x-" + c.lowercase()
    }

    private fun buildTracks() {
        val o = out ?: return
        var any = false
        var videoDur = C.TIME_UNSET
        for (s in streams) {
            val f = s.format ?: continue
            val t = o.track(s.index, if (s.isVideo) C.TRACK_TYPE_VIDEO else C.TRACK_TYPE_AUDIO)
            t.format(f)
            s.track = t
            any = true
            if (s.isVideo && videoDur == C.TIME_UNSET && s.length > 0) videoDur = frameTimeUs(s, s.length)
        }
        if (!any) throw ParserException.createForMalformedContainer("AVI: no usable streams", null)
        durationUs = if (videoDur != C.TIME_UNSET) videoDur
        else if (totalFrames > 0 && microSecPerFrame > 0) totalFrames * microSecPerFrame else C.TIME_UNSET
        o.endTracks()
    }

    private fun frameTimeUs(s: Stream, frames: Long) = frames * s.scale * 1_000_000L / s.rate

    private fun finishWithoutIndex() {
        // no index: plays from the start, seeking jumps back to the start
        val start = moviStart
        val dur: Long = durationUs
        out?.seekMap(object : SeekMap {
            override fun isSeekable(): Boolean = true
            override fun getDurationUs(): Long = dur
            override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints =
                SeekMap.SeekPoints(SeekPoint(0, start))
        })
        state = S_SAMPLES
    }

    // ---------- index ----------

    private fun readIndex(input: ExtractorInput) {
        val hdr = ByteArray(8)
        val ok = input.readFully(hdr, 0, 8, true)
        if (!ok || cc(hdr, 0) != "idx1") { finishWithoutIndex(); state = S_INDEX; return }
        val size = le32(hdr, 4)
        if (size <= 0 || size > (96L shl 20)) { finishWithoutIndex(); state = S_INDEX; return }
        val data = ByteArray(size.toInt())
        input.readFully(data, 0, data.size)
        val n = data.size / 16
        val off = LongArray(n); val sz = IntArray(n); val fl = ByteArray(n); val st = ByteArray(n)
        var count = 0
        var firstOffset = -1L
        for (k in 0 until n) {
            val p = k * 16
            val id = cc(data, p)
            val d0 = id[0] - '0'; val d1 = id[1] - '0'
            val suffix = id.substring(2)
            if (d0 !in 0..9 || d1 !in 0..9 || (suffix != "dc" && suffix != "db" && suffix != "wb")) continue
            val streamIdx = d0 * 10 + d1
            if (streamIdx >= streams.size) continue
            if (firstOffset < 0) firstOffset = le32(data, p + 8)
            off[count] = le32(data, p + 8)
            fl[count] = (if (le32(data, p + 4) and 0x10L != 0L) 1 else 0).toByte()
            sz[count] = le32(data, p + 12).toInt()
            st[count] = streamIdx.toByte()
            count++
        }
        if (count == 0) { finishWithoutIndex(); state = S_INDEX; return }
        val base = if (firstOffset == moviStart) 0L else moviStart - 4
        for (k in 0 until count) off[k] += base
        for (k in 1 until count) if (off[k] <= off[k - 1]) { finishWithoutIndex(); state = S_INDEX; return }
        eOff = off.copyOf(count); eSize = sz.copyOf(count); eFlags = fl.copyOf(count); eStream = st.copyOf(count)
        hasIndex = true

        // video key frames with timestamps (same maths as while reading)
        val video = streams.firstOrNull { it.isVideo && it.track != null }
        val counters = LongArray(streams.size)
        val times = ArrayList<Long>(); val offs = ArrayList<Long>()
        val allTimes = ArrayList<Long>(); val allOffs = ArrayList<Long>()
        for (k in 0 until count) {
            val si = eStream[k].toInt()
            if (video != null && si == video.index) {
                val t = frameTimeUs(video, counters[si])
                allTimes += t; allOffs += eOff[k]
                if (eFlags[k].toInt() == 1) { times += t; offs += eOff[k] }
            }
            counters[si]++
        }
        if (times.isEmpty()) { times.addAll(allTimes); offs.addAll(allOffs) }
        kfTimes = times.toLongArray(); kfOffsets = offs.toLongArray()
        val dur = durationUs
        val startPos = moviStart
        out?.seekMap(object : SeekMap {
            override fun isSeekable() = kfTimes.isNotEmpty()
            override fun getDurationUs() = dur
            override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
                if (kfTimes.isEmpty()) return SeekMap.SeekPoints(SeekPoint(0, startPos))
                var lo = 0; var hi = kfTimes.size - 1; var best = 0
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    if (kfTimes[mid] <= timeUs) { best = mid; lo = mid + 1 } else hi = mid - 1
                }
                return SeekMap.SeekPoints(SeekPoint(kfTimes[best], kfOffsets[best]))
            }
        })
    }

    // ---------- samples ----------

    private fun readChunk(input: ExtractorInput): Int {
        val hdr = ByteArray(8)
        val pos = input.position
        if (!input.readFully(hdr, 0, 8, true)) return Extractor.RESULT_END_OF_INPUT
        val id = cc(hdr, 0)
        val size = le32(hdr, 4)
        if (id == "RIFF" || id == "LIST") { input.skipFully(4); return Extractor.RESULT_CONTINUE }
        val d0 = id[0] - '0'; val d1 = id[1] - '0'
        val suffix = id.substring(2)
        val media = d0 in 0..9 && d1 in 0..9 && (suffix == "dc" || suffix == "db" || suffix == "wb")
        val st = if (media) streams.getOrNull(d0 * 10 + d1) else null
        val track = st?.track
        if (st == null || track == null || size > Int.MAX_VALUE) {
            skipChunk(input, size)
            return Extractor.RESULT_CONTINUE
        }
        val n = size.toInt()
        if (st.isVideo) {
            val ts = frameTimeUs(st, st.chunkCount)
            if (n > 0) {
                var key = st.chunkCount == 0L
                if (hasIndex) {
                    val k = java.util.Arrays.binarySearch(eOff, pos)
                    if (k >= 0) key = eFlags[k].toInt() == 1
                    else if (kfTimes.isEmpty()) key = true
                }
                pushSample(input, track, n)
                track.sampleMetadata(ts, if (key) C.BUFFER_FLAG_KEY_FRAME else 0, n, 0, null)
            }
        } else if (n > 0) {
            if (st.mp3) {
                val data = ByteArray(n)
                input.readFully(data, 0, n)
                emitMp3(st, track, data)
            } else {
                val ts = if (st.sampleSize > 0) (st.byteCount / st.sampleSize) * st.scale * 1_000_000L / st.rate
                else frameTimeUs(st, st.chunkCount)
                pushSample(input, track, n)
                track.sampleMetadata(ts, C.BUFFER_FLAG_KEY_FRAME, n, 0, null)
            }
        }
        st.chunkCount++; st.byteCount += n
        if (size and 1L != 0L) input.readFully(ByteArray(1), 0, 1, true)
        return Extractor.RESULT_CONTINUE
    }

    private fun pushSample(input: ExtractorInput, track: TrackOutput, size: Int) {
        var rem = size
        while (rem > 0) {
            val r = track.sampleData(input, rem, false)
            if (r == C.RESULT_END_OF_INPUT) throw EOFException()
            rem -= r
        }
    }

    private fun emitMp3(s: Stream, track: TrackOutput, data: ByteArray) {
        val buf = if (s.carry.isEmpty()) data else s.carry + data
        var i = 0
        while (i + 4 <= buf.size) {
            val len = mp3FrameLength(buf, i)
            if (len <= 0) { i++; continue }
            if (i + len > buf.size) break
            val ts = s.mp3Samples * 1_000_000L / maxOf(s.sampleRate, 1)
            track.sampleData(ParsableByteArray(buf.copyOfRange(i, i + len)), len)
            track.sampleMetadata(ts, C.BUFFER_FLAG_KEY_FRAME, len, 0, null)
            s.mp3Samples += mp3SamplesPerFrame(buf, i)
            i += len
        }
        s.carry = if (i < buf.size && buf.size - i < 8192) buf.copyOfRange(i, buf.size) else ByteArray(0)
    }

    private fun mp3FrameLength(b: ByteArray, i: Int): Int {
        val b1 = b[i + 1].toInt() and 0xFF
        if ((b[i].toInt() and 0xFF) != 0xFF || (b1 and 0xE0) != 0xE0) return 0
        val ver = (b1 shr 3) and 3
        val layer = (b1 shr 1) and 3
        val b2 = b[i + 2].toInt() and 0xFF
        val brIdx = (b2 shr 4) and 0xF
        val srIdx = (b2 shr 2) and 3
        val pad = (b2 shr 1) and 1
        if (ver == 1 || layer == 0 || brIdx == 0 || brIdx == 15 || srIdx == 3) return 0
        val v1 = ver == 3
        val sr = (when (ver) { 3 -> intArrayOf(44100, 48000, 32000); 2 -> intArrayOf(22050, 24000, 16000); else -> intArrayOf(11025, 12000, 8000) })[srIdx]
        val br = 1000 * when (layer) {
            3 -> if (v1) MP1_L1[brIdx] else MP2_L1[brIdx]
            2 -> if (v1) MP1_L2[brIdx] else MP2_L23[brIdx]
            else -> if (v1) MP1_L3[brIdx] else MP2_L23[brIdx]
        }
        return when (layer) {
            3 -> (12 * br / sr + pad) * 4
            2 -> 144 * br / sr + pad
            else -> (if (v1) 144 else 72) * br / sr + pad
        }
    }

    private fun mp3SamplesPerFrame(b: ByteArray, i: Int): Int {
        val b1 = b[i + 1].toInt() and 0xFF
        val ver = (b1 shr 3) and 3
        return when ((b1 shr 1) and 3) { 3 -> 384; 2 -> 1152; else -> if (ver == 3) 1152 else 576 }
    }

    // ---------- little helpers ----------

    private fun cc(b: ByteArray, i: Int): String =
        String(charArrayOf((b[i].toInt() and 0xFF).toChar(), (b[i + 1].toInt() and 0xFF).toChar(),
            (b[i + 2].toInt() and 0xFF).toChar(), (b[i + 3].toInt() and 0xFF).toChar()))

    private fun le32(b: ByteArray, i: Int): Long =
        ((b[i].toLong() and 0xFF) or ((b[i + 1].toLong() and 0xFF) shl 8) or
            ((b[i + 2].toLong() and 0xFF) shl 16) or ((b[i + 3].toLong() and 0xFF) shl 24))

    private fun le16(b: ByteArray, i: Int): Int = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
}
