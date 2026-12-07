package com.mortefer.faultline.core

/** Byte helpers. Every integer on the VNCI wire is big-endian (docs/PROTOCOL.md). */

fun ByteArray.toHex(separator: String = " "): String = joinToString(separator) { "%02x".format(it.toInt() and 0xFF) }

fun String.hexToBytes(): ByteArray {
    val s = filterNot { it.isWhitespace() }
    require(s.length % 2 == 0) { "odd number of hex digits" }
    return ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

internal fun ByteArray.u8(offset: Int): Int = this[offset].toInt() and 0xFF

internal fun ByteArray.u16(offset: Int): Int = (u8(offset) shl 8) or u8(offset + 1)

internal fun ByteArray.u32(offset: Int): Long = (u16(offset).toLong() shl 16) or u16(offset + 2).toLong()

internal fun ByteArray.putU16(
    offset: Int,
    value: Int,
) {
    this[offset] = (value ushr 8).toByte()
    this[offset + 1] = value.toByte()
}

internal fun ByteArray.putU32(
    offset: Int,
    value: Long,
) {
    putU16(offset, (value ushr 16).toInt())
    putU16(offset + 2, value.toInt())
}

/** Printable ASCII of a UDS data field (trailing NULs and spaces trimmed), or null if it is binary. */
fun ByteArray.asciiOrNull(): String? {
    val trimmed = dropLastWhile { it == 0.toByte() }
    if (trimmed.isEmpty() || trimmed.any { it < 0x20 || it > 0x7E }) return null
    return String(trimmed.toByteArray(), Charsets.US_ASCII).trimEnd()
}

/** NUL-separated ASCII fields of a discovery / lock message body, empty fields dropped. */
internal fun ByteArray.nulSeparatedStrings(): List<String> =
    String(this, Charsets.ISO_8859_1).split('\u0000').filter { it.isNotEmpty() }
