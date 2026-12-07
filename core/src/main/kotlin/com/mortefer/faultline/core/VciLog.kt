package com.mortefer.faultline.core

/** Receives one line per wire message or notable event (hex dumps included). Must be thread-safe. */
fun interface VciLog {
    fun log(line: String)

    companion object {
        val NONE = VciLog { }
    }
}

/** Anything that went wrong talking to the VNCI. */
open class VciException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** A request was refused by [SafetyPolicy] before reaching the socket. */
class SafetyViolation(
    message: String,
) : VciException(message)
