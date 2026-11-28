package de.olidoh.modplayer.data

import java.net.URLDecoder

/** Einfacher Leser für M3U/M3U8-Playlists. */
object M3u {
    data class Entry(val fileName: String, val folderName: String, val extTitle: String?)

    /** M3U8 ist UTF-8, ältere M3U-Dateien oft Latin-1. */
    fun decode(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8)
        return if ('�' in utf8) String(bytes, Charsets.ISO_8859_1) else utf8
    }

    /** Vereinfachte Schreibweise für den Vergleich: ohne Klammern, „feat.“, Satzzeichen und Akzente. */
    fun norm(s: String): String {
        var x = s.lowercase()
        x = x.replace(Regex("\\([^)]*\\)|\\[[^\\]]*\\]"), " ")
        x = x.replace(Regex("\\b(feat|ft|featuring)\\b.*"), " ")
        x = java.text.Normalizer.normalize(x, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        x = x.replace("&", " and ").replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        return x.trim().replace(Regex(" +"), " ")
    }

    fun parse(text: String): List<Entry> {
        val result = mutableListOf<Entry>()
        var pendingTitle: String? = null
        for (raw in text.removePrefix("﻿").lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF", ignoreCase = true) ->
                    pendingTitle = line.substringAfter(',', "").trim().ifBlank { null }
                line.startsWith("#") -> Unit
                else -> {
                    val path = runCatching { URLDecoder.decode(line.replace("+", "%2B"), "UTF-8") }.getOrDefault(line)
                        .replace('\\', '/')
                        .substringBefore('?')
                    val parts = path.trimEnd('/').split('/')
                    result += Entry(
                        fileName = parts.last(),
                        folderName = parts.getOrNull(parts.size - 2).orEmpty(),
                        extTitle = pendingTitle,
                    )
                    pendingTitle = null
                }
            }
        }
        return result
    }
}
