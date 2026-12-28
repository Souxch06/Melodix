package com.melodix.desktop

import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset

/** What a music file says of itself; an empty text or a 0 when it does not. */
internal data class Tags(val title: String = "", val artist: String = "", val album: String = "", val durationMs: Long = 0, val hasCover: Boolean = false)

/** [file]'s tags; what is missing comes from its name, "Artist - Title". A broken file is never an error. */
internal fun readTags(file: File): Tags {
    val read = runCatching { TagReader(file, false).use { it.read() } }.getOrDefault(Tags())
    if (read.title.isNotBlank()) return read
    val name = file.nameWithoutExtension.replace('_', ' ').replace(Regex("""^\d{1,3}\s*[.\-]\s*"""), "").trim().ifEmpty { file.nameWithoutExtension }
    val parts = name.split(Regex("""\s+[-–]\s+"""), limit = 2)
    return if (parts.size == 2 && read.artist.isBlank()) read.copy(artist = parts[0], title = parts[1]) else read.copy(title = parts.last())
}

/** The picture in [file], or null. */
internal fun readCover(file: File): ByteArray? = runCatching { TagReader(file, true).use { it.read(); it.cover } }.getOrNull()

/** ID3v2, FLAC and Ogg comments, MP4 and WAV: the few fields the app shows. Reads the picture itself only when [wantCover]. */
private class TagReader(private val file: File, private val wantCover: Boolean) : java.io.Closeable {
    private val raf = RandomAccessFile(file, "r")
    private val size = raf.length()
    private val texts = HashMap<String, String>()
    private var durationMs = 0L
    private var hasCover = false
    var cover: ByteArray? = null
        private set

    override fun close() = raf.close()

    fun read(): Tags {
        val start = id3(0)
        val head = at(start, 12)
        when {
            head.tag(0) == "fLaC" -> flac(start + 4)
            head.tag(0) == "OggS" -> ogg()
            head.tag(0) == "RIFF" -> wav()
            head.tag(4) == "ftyp" -> mp4(0, size)
            else -> mpeg(start)
        }
        return Tags(texts["title"].orEmpty(), texts["artist"].orEmpty(), texts["album"].orEmpty(), durationMs, hasCover)
    }

    /** [length] bytes at [position], fewer at the end of the file; a size read in a damaged file cannot ask for more than 32 MB. */
    private fun at(position: Long, length: Int): ByteArray {
        if (position < 0 || position >= size || length <= 0) return ByteArray(0)
        val bytes = ByteArray(minOf(length.toLong(), size - position, 32L shl 20).toInt())
        raf.seek(position)
        raf.readFully(bytes)
        return bytes
    }

    private fun keep(field: String, value: String) {
        val clean = value.substringBefore('\u0000').trim()
        if (clean.isNotEmpty()) texts.putIfAbsent(field, clean)
    }

    private fun picture(bytes: () -> ByteArray) {
        hasCover = true
        if (wantCover && cover == null) cover = bytes().takeIf { it.isNotEmpty() }
    }

    // ── ID3v2 (MP3, and sometimes in front of FLAC or inside WAV) ──

    /** Reads the tag at [start]; gives where what follows it starts. */
    private fun id3(start: Long): Long {
        val head = at(start, 10)
        if (head.size < 10 || String(head, 0, 3, Charsets.ISO_8859_1) != "ID3") return start
        val version = head[3].toInt()
        val length = head.syncsafe(6)
        val end = start + 10 + length
        // "Unsynchronisation": a 0 slipped after each FF of the whole tag (2.2, 2.3) or of each frame (2.4).
        val whole = if (head[5].toInt() and 0x80 != 0 && version < 4) at(start + 10, length).resynced() else null
        fun part(p: Int, n: Int) = whole?.let { it.copyOfRange(minOf(p, it.size), minOf(p + n, it.size)) } ?: at(start + 10 + p, n)
        var p = if (head[5].toInt() and 0x40 != 0) part(0, 4).let { if (version >= 4) it.syncsafe(0) else it.int(0) + 4 } else 0
        val idSize = if (version == 2) 3 else 4
        val headSize = if (version == 2) 6 else 10
        while (p + headSize < length) {
            val frame = part(p, headSize)
            if (frame.size < headSize || frame[0].toInt() == 0) break
            val id = String(frame, 0, idSize, Charsets.ISO_8859_1)
            val n = when (version) { 2 -> frame.int(2) and 0xFFFFFF; 3 -> frame.int(4); else -> frame.syncsafe(4) }
            if (n <= 0 || n > length - p) break
            p += headSize
            fun body() = part(p, n).let { b -> if (version >= 4 && frame[9].toInt() and 0x02 != 0) b.drop4(frame[9].toInt() and 0x01).resynced() else b }
            when (id) {
                "TIT2", "TT2" -> keep("title", id3Text(body()))
                "TPE1", "TP1" -> keep("artist", id3Text(body()))
                "TALB", "TAL" -> keep("album", id3Text(body()))
                "APIC" -> picture { body().let { b -> b.copyOfRange(id3TextEnd(b, b.indexOf(0, 1) + 2, b[0].toInt()), b.size) } }
                "PIC" -> picture { body().let { b -> b.copyOfRange(id3TextEnd(b, 5, b[0].toInt()), b.size) } }
            }
            p += n
        }
        return end
    }

    /** A 2.4 frame that tells its real length before its data ([has] 1) starts 4 bytes later. */
    private fun ByteArray.drop4(has: Int) = if (has == 1 && size > 4) copyOfRange(4, size) else this

    private fun id3Text(b: ByteArray): String {
        if (b.size < 2) return ""
        // Said to be Latin-1, written by Windows programs in Windows' own.
        val charset = when (b[0].toInt()) { 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; 3 -> Charsets.UTF_8; else -> Charset.forName("windows-1252") }
        return String(b, 1, b.size - 1, charset)
    }

    private fun id3TextEnd(b: ByteArray, from: Int, encoding: Int): Int {
        val wide = encoding == 1 || encoding == 2
        var i = from
        while (i < b.size && !(b[i].toInt() == 0 && (!wide || i + 1 < b.size && b[i + 1].toInt() == 0))) i += if (wide) 2 else 1
        return minOf(i + if (wide) 2 else 1, b.size)
    }

    private fun ByteArray.resynced(): ByteArray {
        val out = java.io.ByteArrayOutputStream(size)
        forEachIndexed { i, v -> if (!(v.toInt() == 0 && i > 0 && this[i - 1].toInt() == -1)) out.write(v.toInt()) }
        return out.toByteArray()
    }

    /** The length of an MP3 or a raw AAC: the count its first frame gives, or its size at the first frame's rate. */
    private fun mpeg(start: Long) {
        val b = at(start, 64 * 1024)
        val i = (0 until b.size - 4).firstOrNull { b[it].toInt() == -1 && (b[it + 1].toInt() and 0xE0) == 0xE0 && (b[it + 2].toInt() and 0xF0) != 0xF0 } ?: return
        val h = b.int(i)
        val version = h ushr 19 and 3
        val layer = h ushr 17 and 3
        if (layer == 0) return // AAC: the page says it once it plays.
        val rate = (intArrayOf(44100, 48000, 32000).getOrNull(h ushr 10 and 3) ?: return) / when (version) { 3 -> 1; 2 -> 2; else -> 4 }
        val perFrame = if (version == 3 || layer != 1) 1152 else 576
        val side = if (version == 3) (if (h ushr 6 and 3 == 3) 17 else 32) else (if (h ushr 6 and 3 == 3) 9 else 17)
        val xing = i + 4 + side
        val frames = when {
            b.tag(xing) in listOf("Xing", "Info") && b.int(xing + 4) and 1 == 1 -> b.int(xing + 8)
            b.tag(i + 36) == "VBRI" -> b.int(i + 36 + 14)
            else -> 0
        }
        durationMs = if (frames > 0) frames.toLong() * perFrame * 1000 / rate else {
            val rates = when {
                version != 3 -> intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
                layer == 1 -> intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
                else -> intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384, 0)
            }
            val kbps = rates[h ushr 12 and 15]
            if (kbps == 0) 0 else (size - start - i) * 8 / kbps
        }
    }

    // ── FLAC and Ogg ──

    private fun flac(from: Long) {
        var p = from
        while (true) {
            val head = at(p, 4)
            if (head.size < 4) return
            val n = head.int(0) and 0xFFFFFF
            when (head[0].toInt() and 0x7F) {
                0 -> at(p + 4, 34).let { b ->
                    val rate = b.int(10) ushr 12
                    val samples = (b.int(10).toLong() and 0xF shl 32) or (b.int(14).toLong() and 0xFFFFFFFFL)
                    if (rate > 0) durationMs = samples * 1000 / rate
                }
                4 -> comments(at(p + 4, n))
                6 -> picture { flacPicture(at(p + 4, n)) }
            }
            if (head[0].toInt() and 0x80 != 0) return
            p += 4 + n
        }
    }

    private fun flacPicture(b: ByteArray): ByteArray {
        val mime = b.int(4)
        val words = b.int(8 + mime)
        val at = 8 + mime + 4 + words + 16
        return b.copyOfRange(at + 4, minOf(at + 4 + b.int(at), b.size))
    }

    private fun comments(b: ByteArray) {
        var p = 4 + b.intLe(0)
        val count = b.intLe(p)
        p += 4
        repeat(count) {
            if (p + 4 > b.size) return
            val n = b.intLe(p)
            p += 4
            if (n < 0 || p + n > b.size) return
            // A picture is a line of megabytes: only its name is looked at unless it is wanted.
            val field = String(b, p, minOf(n, 40), Charsets.UTF_8).substringBefore('=').uppercase()
            fun value() = String(b, p, n, Charsets.UTF_8).substringAfter('=')
            when (field) {
                "TITLE" -> keep("title", value())
                "ARTIST" -> keep("artist", value())
                "ALBUM" -> keep("album", value())
                "METADATA_BLOCK_PICTURE" -> picture { flacPicture(java.util.Base64.getMimeDecoder().decode(value())) }
            }
            p += n
        }
    }

    /** The first two packets of the stream (its kind, its comments) and the last page's clock. */
    private fun ogg() {
        val packets = ArrayList<ByteArray>()
        val packet = java.io.ByteArrayOutputStream()
        var p = 0L
        while (packets.size < 2 && packet.size() < 32 shl 20) {
            val head = at(p, 27)
            if (head.size < 27 || head.tag(0) != "OggS") return
            val laces = at(p + 27, head[26].toInt() and 0xFF)
            p += 27 + laces.size
            for (lace in laces) {
                val n = lace.toInt() and 0xFF
                packet.write(at(p, n))
                p += n
                if (n < 255) { packets += packet.toByteArray(); packet.reset() }
            }
        }
        val (first, second) = packets
        val opus = String(first, 0, minOf(8, first.size), Charsets.ISO_8859_1) == "OpusHead"
        val rate = if (opus) 48000 else first.intLe(12)
        comments(second.copyOfRange(if (opus) 8 else 7, second.size))
        val tail = at(maxOf(0, size - 65536), 65536)
        val last = (tail.size - 14 downTo 0).firstOrNull { tail.tag(it) == "OggS" } ?: return
        val samples = (tail.intLe(last + 6).toLong() and 0xFFFFFFFFL) or (tail.intLe(last + 10).toLong() shl 32)
        if (rate > 0) durationMs = samples * 1000 / rate
    }

    // ── WAV and MP4 ──

    private fun wav() {
        var p = 12L
        var perSecond = 0
        while (true) {
            val head = at(p, 8)
            if (head.size < 8) return
            val n = head.intLe(4).toLong() and 0xFFFFFFFFL
            when (head.tag(0)) {
                "fmt " -> perSecond = at(p + 8, 16).intLe(8)
                "data" -> if (perSecond > 0) durationMs = minOf(n, size - p - 8) * 1000 / perSecond
                "id3 ", "ID3 " -> id3(p + 8)
                "LIST" -> at(p + 8, n.toInt()).let { b ->
                    var i = 4
                    while (i + 8 <= b.size) {
                        val length = b.intLe(i + 4)
                        if (length < 0 || i + 8 + length > b.size) break
                        val field = when (b.tag(i)) { "INAM" -> "title"; "IART" -> "artist"; "IPRD" -> "album"; else -> null }
                        if (field != null) keep(field, String(b, i + 8, length, Charsets.UTF_8))
                        i += 8 + length + (length and 1)
                    }
                }
            }
            p += 8 + n + (n and 1)
        }
    }

    private fun mp4(from: Long, to: Long) {
        var p = from
        while (p + 8 <= to) {
            val head = at(p, 16)
            if (head.size < 8) return
            val short = head.int(0).toLong() and 0xFFFFFFFFL
            val start = p + if (short == 1L) 16 else 8
            val end = when (short) { 0L -> to; 1L -> p + head.long(8); else -> p + short }
            if (end <= p || end > to) return
            fun value() = at(start + 16, (end - start - 16).toInt())
            when (head.tag(4)) {
                "moov", "udta", "ilst" -> mp4(start, end)
                "meta" -> mp4(start + 4, end)
                "mvhd" -> at(start, 32).let { b ->
                    val long = b[0].toInt() == 1
                    val scale = b.int(if (long) 20 else 12)
                    val length = if (long) b.long(24) else b.int(16).toLong() and 0xFFFFFFFFL
                    if (scale > 0) durationMs = length * 1000 / scale
                }
                "\u00A9nam" -> keep("title", String(value(), Charsets.UTF_8))
                "\u00A9ART" -> keep("artist", String(value(), Charsets.UTF_8))
                "\u00A9alb" -> keep("album", String(value(), Charsets.UTF_8))
                "covr" -> picture { at(start + 16, at(start, 4).int(0) - 16) }
            }
            p = end
        }
    }
}

// Past the end reads as 0: a cut file gives no tag, not an error.
private fun ByteArray.byte(i: Int) = getOrElse(i) { 0 }.toInt() and 0xFF
private fun ByteArray.tag(i: Int) = String(CharArray(4) { byte(i + it).toChar() })
private fun ByteArray.int(i: Int) = byte(i) shl 24 or (byte(i + 1) shl 16) or (byte(i + 2) shl 8) or byte(i + 3)
private fun ByteArray.intLe(i: Int) = byte(i + 3) shl 24 or (byte(i + 2) shl 16) or (byte(i + 1) shl 8) or byte(i)
private fun ByteArray.long(i: Int) = int(i).toLong() shl 32 or (int(i + 4).toLong() and 0xFFFFFFFFL)
private fun ByteArray.syncsafe(i: Int) = byte(i) shl 21 or (byte(i + 1) shl 14) or (byte(i + 2) shl 7) or byte(i + 3)
private fun ByteArray.indexOf(value: Int, from: Int): Int = (from until size).firstOrNull { this[it].toInt() == value } ?: size
