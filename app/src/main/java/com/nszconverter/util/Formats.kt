package com.nszconverter.util

/** Qué hacer con un archivo según su extensión. */
enum class ConversionMode { COMPRESS, DECOMPRESS }

object Formats {
    private val map = mapOf(
        "nsp" to ("nsz" to ConversionMode.COMPRESS),
        "xci" to ("xcz" to ConversionMode.COMPRESS),
        "nsz" to ("nsp" to ConversionMode.DECOMPRESS),
        "xcz" to ("xci" to ConversionMode.DECOMPRESS),
    )

    fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun isSupported(name: String): Boolean = extensionOf(name) in map

    fun modeOf(name: String): ConversionMode? = map[extensionOf(name)]?.second

    /** "Game [v0].nsp" -> "Game [v0].nsz" */
    fun outputName(name: String): String {
        val ext = extensionOf(name)
        val out = map[ext]?.first ?: return name
        return name.dropLast(ext.length) + out
    }

    /** Estimación de tamaño de salida (NSZ suele quedar ~60-80% del NSP). */
    fun estimateOutputBytes(name: String, size: Long): Long = when (modeOf(name)) {
        ConversionMode.COMPRESS -> (size * 0.75).toLong()
        ConversionMode.DECOMPRESS -> (size * 1.35).toLong()
        null -> size
    }
}
