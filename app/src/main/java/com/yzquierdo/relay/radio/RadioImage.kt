package com.yzquierdo.relay.radio

/**
 * A full copy of the radio's main memory plus the 8-byte ident it reported.
 *
 * Backup file format = ident (8 bytes) + main memory (0x1800). This is the same prefix CHIRP uses for
 * UV-5R .img files, so CHIRP UV-5R images can be loaded too (anything after the main block is ignored).
 */
class RadioImage(val ident: ByteArray, val mem: ByteArray) {
    init {
        require(mem.size == Uv5rLayout.MAIN_SIZE) { "Bad memory size" }
    }

    fun copy() = RadioImage(ident.copyOf(), mem.copyOf())

    val identHex: String get() = ident.joinToString(" ") { "%02X".format(it) }

    fun toBackup(): ByteArray = ident.copyOf(8) + mem

    companion object {
        fun fromBackup(bytes: ByteArray): RadioImage {
            require(bytes.size >= 8 + Uv5rLayout.MAIN_SIZE) { "File too small to be a UV-5R image" }
            return RadioImage(bytes.copyOfRange(0, 8), bytes.copyOfRange(8, 8 + Uv5rLayout.MAIN_SIZE))
        }

        /** An empty image for editing offline before the first read. */
        fun blank(): RadioImage = RadioImage(ByteArray(8), ByteArray(Uv5rLayout.MAIN_SIZE) { 0xFF.toByte() })
    }
}
