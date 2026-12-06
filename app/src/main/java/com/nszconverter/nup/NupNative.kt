package com.nszconverter.nup

/** libnupnative: Peanuts Native's importer (MIT) + zstd, see src/main/cpp. */
object NupNative {
    init { System.loadLibrary("nupnative") }

    /** "" or the reason the keys didn't load. A title.keys beside prod.keys is read too. */
    @JvmStatic external fun loadKeys(prodKeysPath: String): String

    /** JSON array of the titles in an NSP/NSZ/XCI/XCZ, or {"error": ...}. */
    @JvmStatic external fun probe(path: String): String

    /** One .nup of a game's dumps; "" on success, else the reason. */
    @JvmStatic external fun writeNup(
        out: String,
        inputs: Array<String>,
        baseTitleId: String,
        keepBase: Boolean,
        level: Int,
        maxCompressBytes: Long,
        threads: Int,
        tmpDir: String,
    ): String

    /** A title's icon as a PNG file at [outPng]; titleId "" = the first title that has one. "" or the reason. Keys must be loaded. */
    @JvmStatic external fun icon(path: String, titleId: String, outPng: String): String

    /** The updates-without-the-base check (cpp nx_basemap.c): JSON, or {"error": ...}. Reads the whole base. */
    /** Updates without the base file: an update's index from its file alone ("" or the reason). */
    @JvmStatic external fun makeKmap(updateFile: String, outPath: String): String
    /** The next writeNup's virtual base: a resolved index and the .nup it points into ("" , "" to clear). "" or the reason. */
    @JvmStatic external fun setVbase(resolvedIndex: String, nup: String): String
    /** Does the .nup hold every base byte this update reads? {"need","missing"} or {"error"}. */
    @JvmStatic external fun vbaseCheck(updateFile: String, resolvedIndex: String, nup: String): String
    /** The base game's bytes outside its files, saved for later updates without the base file: {"bytes","records","title"} or {"error"}. */
    @JvmStatic external fun makeGaps(baseFile: String, outPath: String): String
    /** Those saved bytes for the next index loaded ("" none). */
    @JvmStatic external fun vbaseGaps(path: String)

    /** How much of the base's RomFS an update reuses (its patch table only; seconds): JSON, or {"error": ...}. */
    @JvmStatic external fun bktrCoverage(baseFile: String, updateFile: String): String

    @JvmStatic external fun basemapCheck(baseFile: String, shasFile: String, blocksFile: String): String

    @JvmStatic external fun cancel()

    /** "<step>\t<done>\t<total>" */
    @JvmStatic external fun progress(): String
}
