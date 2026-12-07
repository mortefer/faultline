package com.mortefer.faultline.data

import java.io.BufferedWriter
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Writes every log line of a VNCI session (wire traffic included) to `files/logs/<yyyyMMdd-HHmmss>.log`
 * for later debugging. Each line is flushed, so the file survives a crash. Only the newest [KEEP]
 * files are kept. Debug builds: `adb shell run-as com.mortefer.faultline ls files/logs`, then
 * `adb exec-out run-as com.mortefer.faultline cat files/logs/<name> > <name>`.
 */
class SessionLog(
    filesDir: File,
) {
    private val dir = File(filesDir, "logs")
    private var writer: BufferedWriter? = null

    /** Name of the file being written, e.g. `20261201-153012.log`; null between sessions. */
    @Volatile
    var currentName: String? = null
        private set

    @Synchronized
    fun start() {
        stop()
        dir.mkdirs()
        val name = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".log"
        writer = File(dir, name).bufferedWriter()
        currentName = name
        prune()
    }

    @Synchronized
    fun write(line: String) {
        val w = writer ?: return
        runCatching {
            w.write(line)
            w.newLine()
            w.flush()
        }
    }

    @Synchronized
    fun stop() {
        runCatching { writer?.close() }
        writer = null
        currentName = null
    }

    private fun prune() {
        dir
            .listFiles { f -> f.name.endsWith(".log") }
            ?.sortedByDescending { it.name }
            ?.drop(KEEP)
            ?.forEach { it.delete() }
    }

    companion object {
        const val KEEP = 30
    }
}
