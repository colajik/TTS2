package com.colajik.tts

import java.io.*

fun segments(text: String, max: Int = 400): List<String> =
    text.split(Regex("(?<=[.!?…])\\s+|\\n+")).flatMap { s ->
        val out = mutableListOf<String>()
        var rest = s.trim()
        while (rest.length > max) {
            val cut = rest.lastIndexOf(' ', max).takeIf { it > 0 } ?: max
            out += rest.substring(0, cut); rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out += rest
        out
    }

fun pronounce(text: String, dict: Map<String, String>) = dict.entries.fold(text) { t, (word, say) ->
    Regex("(?<![\\p{L}\\p{N}])${Regex.escape(word)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
        .replace(t, Regex.escapeReplacement(say))
}

private class Wav(val file: File, val fmt: ByteArray, val start: Long, val size: Long)

private fun parse(file: File) = RandomAccessFile(file, "r").use { f ->
    f.seek(12)
    var fmt: ByteArray? = null
    while (f.filePointer + 8 <= f.length()) {
        val id = ByteArray(4).also { f.readFully(it) }.decodeToString()
        val size = Integer.reverseBytes(f.readInt()).toLong() and 0xffffffffL
        if (id == "data") {
            val left = f.length() - f.filePointer
            return@use Wav(file, fmt ?: error("Bad WAV"), f.filePointer, if (size in 1..left) size else left)
        }
        if (id == "fmt ") fmt = ByteArray(size.toInt()).also { f.readFully(it) }
        else f.seek(f.filePointer + size + (size and 1))
    }
    error("The voice engine did not produce a WAV file")
}

/** Joins WAV parts by streaming, so long scripts are never held in memory. */
fun joinWav(files: List<File>, out: OutputStream) {
    val parts = files.map(::parse)
    val fmt = parts.first().fmt
    require(parts.all { it.fmt.contentEquals(fmt) }) { "Segments have different audio formats" }
    val total = parts.sumOf { it.size }
    fun le(v: Long) = out.write(ByteArray(4) { (v shr (8 * it)).toByte() })
    out.write("RIFF".toByteArray()); le(20 + fmt.size + total)
    out.write("WAVEfmt ".toByteArray()); le(fmt.size.toLong()); out.write(fmt)
    out.write("data".toByteArray()); le(total)
    parts.forEach { p ->
        FileInputStream(p.file).use { input ->
            input.channel.position(p.start)
            val buf = ByteArray(8192); var left = p.size
            while (left > 0) {
                val n = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                if (n < 0) break
                out.write(buf, 0, n); left -= n
            }
        }
    }
}
