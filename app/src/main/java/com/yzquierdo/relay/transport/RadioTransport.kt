package com.yzquierdo.relay.transport

import java.io.Closeable

/** A byte pipe to the radio's programming port: USB serial cable or a Bluetooth serial bridge. */
interface RadioTransport : Closeable {
    val label: String

    fun write(data: ByteArray)

    /** Reads up to [n] bytes, returning fewer if [timeoutMs] passes first. */
    fun read(n: Int, timeoutMs: Int): ByteArray

    /** Discards anything already buffered from the radio. */
    fun clearInput()
}

open class RadioIoException(message: String) : Exception(message)

class IdentMismatchException(val imageIdent: String, val radioIdent: String) :
    RadioIoException("This data came from a radio with ident $imageIdent, but the connected radio reports $radioIdent.")
