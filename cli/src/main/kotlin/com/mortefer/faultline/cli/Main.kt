package com.mortefer.faultline.cli

import com.mortefer.faultline.core.AddressBook
import com.mortefer.faultline.core.ComLink
import com.mortefer.faultline.core.ComParams
import com.mortefer.faultline.core.Diagnostics
import com.mortefer.faultline.core.Discovery
import com.mortefer.faultline.core.LinkProtocol
import com.mortefer.faultline.core.ModuleList
import com.mortefer.faultline.core.SafetyViolation
import com.mortefer.faultline.core.Transport
import com.mortefer.faultline.core.Uds
import com.mortefer.faultline.core.VciException
import com.mortefer.faultline.core.VciLog
import com.mortefer.faultline.core.VciSession
import com.mortefer.faultline.core.VciTls
import com.mortefer.faultline.core.toHex
import java.io.File
import java.io.PrintWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.system.exitProcess

private const val USAGE = """
faultline: talk to a VNCI 6154A from the command line (read-only in this version)

Usage: faultline <command> [options]

Commands:
  find-vci            multicast discovery of VNCIs on the current network
  info                lock, TLS, greeting, battery voltage, ignition, WiFi signal
  ident  <module>     identification of one module
  dtc    <module>     stored faults of one module; --details adds UDS extended data (19 06)
  scan                functional tester present (3E 00) with ODIS's A6 ID table; lists responders
                      --names  also reads each responder's system name (F197) and own address (2A2F)
                      --wide   accept responses from every 11-bit ID (functional request still goes to 0x700 only)
  modules             the gateway's installation list (UDS 0x710, else TP2.0 0x1F) + functional 3E 00,
                      each module resolved to a transport; TP2.0 modules are opened to read their name
  clear  <module>     CLEARS the stored faults of one module (the only write). Ignition on, engine off.
                      Shows the faults, asks you to type CLEAR, sends the clear once, reads the faults again.
                      --engine-running-ok  skip the "battery above 13.5 V = engine running" check

<module> (one of):
  --address 17        diagnostic address, looked up in the VW address lookup (first entry; on an
                      unfamiliar car prefer --module / --tp20 from the "modules" output)
  --module 0x714      UDS request CAN ID (response = request + 0x6A, or + 8 for 0x7E0-0x7E7)
  --tp20 0x26         TP2.0 destination
  default: --address 17

Options:
  --host <ip>         VNCI address (default ${VciSession.DEFAULT_HOST})
  --any-cert          accept any VNCI certificate (default: only the known one; fingerprint is logged)
  --odis-startup      send IoCtls 83/85/86 after the greeting, like ODIS
  --log <file>        wire log (default logs/faultline-<time>.log)
"""

private class Args(
    argv: Array<String>,
) {
    val command: String? = argv.firstOrNull()
    private val rest = argv.drop(1)

    fun flag(name: String) = name in rest

    fun value(name: String): String? = rest.indexOf(name).takeIf { it >= 0 }?.let { rest.getOrNull(it + 1) }
}

fun main(argv: Array<String>) {
    val args = Args(argv)
    if (args.command == null || args.command in setOf("--help", "-h", "help") || args.flag("--help")) {
        println(USAGE.trimIndent())
        return
    }
    val logFile =
        File(
            args.value("--log")
                ?: "logs/faultline-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))}.log",
        )
    logFile.absoluteFile.parentFile.mkdirs()
    PrintWriter(logFile.bufferedWriter(), true).use { writer ->
        val start = System.currentTimeMillis()
        val log =
            VciLog { line ->
                synchronized(writer) {
                    writer.println("%8.3f  %s".format((System.currentTimeMillis() - start) / 1000.0, line))
                }
            }
        val code =
            try {
                run(args, log)
                0
            } catch (e: SafetyViolation) {
                System.err.println("refused: ${e.message}")
                2
            } catch (e: VciException) {
                System.err.println("error: ${e.message}")
                log.log("error: $e")
                1
            } catch (e: Exception) {
                System.err.println("error: $e")
                log.log("error: ${e.stackTraceToString()}")
                1
            }
        println("wire log: ${logFile.path}")
        if (code != 0) exitProcess(code)
    }
}

private fun run(
    args: Args,
    log: VciLog,
) {
    val host = args.value("--host") ?: VciSession.DEFAULT_HOST
    if (args.command == "find-vci") return findVci(log)
    if (args.command !in setOf("info", "ident", "dtc", "scan", "modules", "clear")) {
        throw IllegalArgumentException("unknown command '${args.command}', see --help")
    }
    val target = if (args.command in setOf("ident", "dtc", "clear")) parseTarget(args) else null
    val expected = if (args.flag("--any-cert")) null else VciTls.KNOWN_MBEDTLS_TEST_CERT_SHA256
    VciSession.open(host, log, expected, odisStartup = args.flag("--odis-startup")).use { session ->
        println("connected: ${session.modules}")
        when (args.command) {
            "info" -> info(session)
            "ident" -> withModule(session, target!!) { ident(it) }
            "dtc" -> withModule(session, target!!) { dtc(it, args.flag("--details")) }
            "scan" -> scan(session, args.flag("--names"), args.flag("--wide"))
            "modules" -> modules(session)
            "clear" -> clear(session, target!!, args.flag("--engine-running-ok"))
        }
    }
}

// ---------------------------------------------------------------------------------- clear (the only write)

private fun clear(
    session: VciSession,
    target: Target,
    engineRunningOk: Boolean,
) {
    val pre = Diagnostics.clearPreconditions(session)
    println("ignition ${if (pre.ignitionOn) "on" else "OFF"}, battery %.2f V".format(pre.batteryMillivolts / 1000.0))
    if (!pre.ignitionOn) throw VciException("ignition is off: switch it on (engine off) and try again")
    if (pre.engineProbablyRunning && !engineRunningOk) {
        throw VciException(
            "battery above %.1f V: the engine is probably running. Switch the engine off (ignition on) and try again"
                .format(Diagnostics.ENGINE_RUNNING_MILLIVOLTS / 1000.0) +
                ", or pass --engine-running-ok if a charger is connected",
        )
    }
    println("module ${target.label}")
    session.openLink(target.transport).use { link ->
        val before = Diagnostics.readDtcs(link)
        before.problems.forEach { println("  problem: $it") }
        if (before.dtcs.isEmpty()) {
            println("  no stored faults: nothing to clear")
            return
        }
        println("  stored faults (${before.dtcs.size}):")
        before.dtcs.forEach { println("    $it") }
        print("Type CLEAR to erase the fault memory of this module (anything else cancels): ")
        System.out.flush()
        if (readlnOrNull()?.trim() != "CLEAR") {
            println("cancelled, nothing sent")
            return
        }
        val result = Diagnostics.clearDtcs(link)
        println("clear: ${result.detail}")
        val after = Diagnostics.readDtcs(link)
        after.problems.forEach { println("  problem: $it") }
        if (after.dtcs.isEmpty()) {
            println("  faults after clearing: none")
        } else {
            println("  faults after clearing (${after.dtcs.size}); these came back, so the cause is still present:")
            after.dtcs.forEach { println("    $it") }
        }
    }
}

// ---------------------------------------------------------------------------------- targets

private data class Target(
    val transport: Transport,
    val label: String,
)

private fun parseInt(s: String) = if (s.startsWith("0x", true)) s.substring(2).toInt(16) else s.toInt()

private fun parseTarget(args: Args): Target {
    args.value("--module")?.let {
        val request = parseInt(it)
        val response = Uds.responseIdFor(request)
        return Target(Transport.IsoTp(request.toLong(), response.toLong()), "%03X/%03X".format(request, response))
    }
    args.value("--tp20")?.let {
        val dest = parseInt(it)
        return Target(Transport.Tp20(dest), "TP2.0 destination %02X".format(dest))
    }
    val address = (args.value("--address") ?: "17").toInt(16)
    val known =
        AddressBook.byAddress(AddressBook.VW, address).firstOrNull()
            ?: throw IllegalArgumentException(
                "address %02X is not in the address lookup; use --module or --tp20".format(address),
            )
    return Target(known.transport, "${known.addressHex} ${known.name} (${known.transport}, ${known.evidence})")
}

private fun withModule(
    session: VciSession,
    target: Target,
    action: (ComLink) -> Unit,
) {
    println("module ${target.label}")
    session.openLink(target.transport).use(action)
}

// ---------------------------------------------------------------------------------- commands

private fun findVci(log: VciLog) {
    val candidates =
        NetworkInterface.networkInterfaces().toList().filter { it.isUp && !it.isLoopback && it.supportsMulticast() }
    for (nif in candidates) {
        val ip =
            nif.inetAddresses
                .toList()
                .filterIsInstance<Inet4Address>()
                .firstOrNull() ?: continue
        println("searching on ${nif.name} (${ip.hostAddress}) ...")
        for (vci in Discovery.discover(ip, nif, log)) {
            println(
                "  ${vci.model} at ${vci.address.hostAddress} (${vci.ipWithPrefix}), serial ${vci.serial}, status ${vci.status}",
            )
        }
    }
}

private fun info(session: VciSession) {
    println("certificate sha256: ${session.certificateSha256}")
    println("greeting: ${session.greeting?.toHex() ?: "(none)"}")
    println("battery: %.2f V".format(session.batteryMillivolts() / 1000.0))
    println("ignition: ${if (session.ignitionOn()) "on" else "off"}")
    println("WiFi RSSI: ${session.wlanRssi() ?: "?"} dBm")
}

private fun ident(link: ComLink) {
    if (link.protocol == LinkProtocol.UDS) {
        val reply = link.request(Uds.EXTENDED_SESSION).responses.firstOrNull()
        println("  10 03 -> ${reply?.data?.toHex() ?: "no response"}")
    }
    for (value in Diagnostics.readIdent(link)) {
        println("  %04X %-28s %s".format(value.did, Uds.DID_NAMES[value.did] ?: "", value.text))
    }
    if (link.protocol == LinkProtocol.UDS) link.request(Uds.DEFAULT_SESSION)
}

private fun dtc(
    link: ComLink,
    details: Boolean,
) {
    val report = Diagnostics.readDtcs(link)
    report.problems.forEach { println("  problem: $it") }
    if (report.dtcs.isEmpty() && report.problems.isEmpty()) println("  no stored faults")
    for (d in report.dtcs) {
        println("  $d")
        if (details && d.protocol == LinkProtocol.UDS) {
            val request =
                byteArrayOf(
                    0x19,
                    0x06,
                    (d.code ushr 16).toByte(),
                    (d.code ushr 8).toByte(),
                    d.code.toByte(),
                    0xFF.toByte(),
                )
            val reply = link.request(request).responses.firstOrNull()
            println("      19 06 extended data: ${reply?.data?.toHex() ?: "no response"}")
        }
    }
}

/** ODIS's table, optionally widened to accept every 11-bit diagnostic response ID (FINDINGS 10.1). */
private fun scanTable(wide: Boolean): List<ComParams.IdEntry> {
    val table = ComParams.functionalMlbA6
    if (!wide) return table
    val known = table.map { it.responseId }.toSet()
    val extra =
        ((0x76A..0x7DF) + (0x7E8..0x7EF))
            .filter { it.toLong() !in known }
            .map { ComParams.IdEntry.can11(Uds.requestIdFor(it), it) }
    return table + extra
}

private fun functionalResponders(
    session: VciSession,
    wide: Boolean,
): List<Long> =
    session.openFunctionalLink(scanTable(wide)).use { link ->
        val outcome = link.request(Uds.TESTER_PRESENT)
        println(
            "functional 3E 00 on ${link.description}: ${outcome.responses.size} responses, errors ${outcome.errorCodes}",
        )
        outcome.responses
            .map { it.canId }
            .distinct()
            .sorted()
    }

private fun scan(
    session: VciSession,
    names: Boolean,
    wide: Boolean,
) {
    for (responseId in functionalResponders(session, wide)) {
        val requestId = Uds.requestIdFor(responseId.toInt())
        val known = AddressBook.byResponseId(AddressBook.VW, responseId)
        val label = known?.let { "${it.addressHex} ${it.name}" } ?: "(not in lookup)"
        if (!names || responseId > 0x7FF) {
            println("  %03X/%03X  %s".format(requestId, responseId, label))
            continue
        }
        session.openUdsLink(requestId, responseId.toInt()).use { link ->
            val name = Diagnostics.readDid(link, 0xF197)
            val address = Diagnostics.readDid(link, 0x2A2F)
            println(
                "  %03X/%03X  %-38s %-18s %s".format(
                    requestId,
                    responseId,
                    label,
                    name.data?.let(Uds::format) ?: "-",
                    address.data?.let { "reports address ${it.toHex()}" } ?: "",
                ),
            )
        }
    }
}

private fun modules(session: VciSession) {
    val result = ModuleList.read(session)
    println(
        result.gateway?.let { "gateway list from the ${it.description}" } ?: "no gateway list: ${result.gatewayError}",
    )
    println("functional 3E 00: ${result.responders.size} UDS modules answered")
    println("  addr  %-34s %-12s %-6s %-32s %s".format("name (lookup)", "transport", "fault", "from", "reached"))
    for (m in result.modules) {
        val reached =
            when (val t = m.transport) {
                null -> "not supported yet"
                is Transport.IsoTp -> "yes (answered 3E 00)"
                is Transport.Tp20 -> tp20Name(session, t.dest)
            }
        println(
            "  %-5s %-34s %-12s %-6s %-32s %s".format(
                m.addressHex,
                (m.name ?: "(not in lookup)") + if (m.inGatewayList) "" else " (not in gateway list)",
                m.transport?.toString() ?: "-",
                yesNo(m.hasFault),
                m.transportSource,
                reached,
            ),
        )
    }
    if (result.unknownResponders.isNotEmpty()) {
        println("answered 3E 00 but not in the lookup:")
        result.unknownResponders.forEach { println("  %03X/%03X".format(Uds.requestIdFor(it.toInt()), it)) }
    }
}

private fun tp20Name(
    session: VciSession,
    dest: Int,
): String =
    try {
        session.openTp20Link(dest).use { link ->
            val name = Diagnostics.readDid(link, 0xF197)
            val part = Diagnostics.readDid(link, 0xF1AA)
            "yes: ${name.text} ${part.data?.let(Uds::format) ?: ""}".trim()
        }
    } catch (e: VciException) {
        "no (${e.message})"
    }

private fun yesNo(b: Boolean) = if (b) "FAULT" else "-"
