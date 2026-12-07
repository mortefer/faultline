package com.mortefer.faultline.data

import android.content.Context
import com.mortefer.faultline.core.ClearResult
import com.mortefer.faultline.core.ComLink
import com.mortefer.faultline.core.Diagnostics
import com.mortefer.faultline.core.Dtc
import com.mortefer.faultline.core.LinkProtocol
import com.mortefer.faultline.core.ModuleList
import com.mortefer.faultline.core.Transport
import com.mortefer.faultline.core.Uds
import com.mortefer.faultline.core.VciException
import com.mortefer.faultline.core.VciLog
import com.mortefer.faultline.core.VciSession
import com.mortefer.faultline.core.VciTls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.Socket
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * The real car: `:core` talking to the VNCI over its WiFi hotspot. Same steps as the CLI (`modules`,
 * `ident`, `dtc`, `clear`), which were tested at the car. One operation at a time ([mutex]); every
 * module operation opens its own link and closes it again, like the CLI.
 *
 * Modules come from the car's gateway; [com.mortefer.faultline.core.AddressBook.VW] only maps addresses to
 * transports. Modules on 29-bit IDs are listed but not reached.
 */
class VciVehicleRepository(
    context: Context,
    private val settings: AppSettings,
) : VehicleRepository {
    override val sourceDescription = "VNCI 6154A over its WiFi hotspot"

    private val logLines = MutableStateFlow<List<String>>(emptyList())
    override val log: StateFlow<List<String>> = logLines.asStateFlow()
    private val vciLog = VciLog { log(it) }

    private val wifi = VciWifi(context, ::log)
    private val sessionLog = SessionLog(context.applicationContext.filesDir)
    override val logFile: String? get() = sessionLog.currentName
    private val mutex = Mutex()

    @Volatile
    private var session: VciSession? = null
    private var ssid = ""

    /** How each listed module is reached, by address ("17"). */
    private val transports = mutableMapOf<String, Transport>()

    private fun log(line: String) {
        val time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss.SSS"))
        logLines.update { (it + "$time  $line").takeLast(MAX_LOG_LINES) }
        sessionLog.write("$time  $line")
    }

    override suspend fun connect(): VciStatus =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                closeSession()
                sessionLog.start()
                log("app   Faultline session log ${sessionLog.currentName}")
                logFailure("connect") { openSession() }
            }
        }

    override suspend fun reconnect(reuseNetwork: Boolean): VciStatus =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                closeVci()
                log("app   reconnecting${if (reuseNetwork) "" else " (joining the VNCI WiFi again)"}")
                logFailure("reconnect") { openSession(reuseNetwork) }
            }
        }

    private suspend fun openSession(reuseNetwork: Boolean = false): VciStatus {
        val s = settings.load()
        val network =
            (if (reuseNetwork) wifi.current()?.also { log("wifi  reusing the VNCI network") } else null)
                ?: wifi.acquire(s.ssid, s.password)
        ssid = s.ssid
        val host = wifi.vnciHost(network)
        log("vci   connecting to $host")
        val opened =
            try {
                VciSession.open(
                    host = host,
                    log = vciLog,
                    socketFactory = { Socket().also { network.bindSocket(it) } },
                )
            } catch (e: Exception) {
                wifi.release()
                throw e
            }
        session = opened
        if (!opened.certificateSha256.equals(VciTls.KNOWN_MBEDTLS_TEST_CERT_SHA256, ignoreCase = true)) {
            log("tls   NOTE: certificate differs from the tested unit's (${opened.certificateSha256})")
        }
        return status(opened)
    }

    /** Runs [block]; a failure is written to the log (and the session file) before it is passed on. */
    private inline fun <T> logFailure(
        what: String,
        block: () -> T,
    ): T =
        try {
            block()
        } catch (e: Exception) {
            log("app   $what failed: $e")
            throw e
        }

    override suspend fun refreshStatus(): VciStatus = op { status(it) }

    private fun status(s: VciSession) = VciStatus(ssid, s.batteryMillivolts(), s.ignitionOn(), s.wlanRssi())

    override suspend fun disconnect() {
        // Not under the mutex: closing the sockets is what ends a read that is still waiting.
        withContext(Dispatchers.IO) { closeSession() }
    }

    private fun closeSession() {
        closeVci()
        wifi.release()
        sessionLog.stop()
    }

    /** Closes the VNCI session only (WiFi and session log stay). */
    private fun closeVci() {
        session?.let {
            session = null
            runCatching { it.close() }.onFailure { e -> log("vci   close: $e") }
            log("lock  released")
        }
    }

    /**
     * Like the CLI's `modules` ([ModuleList], FINDINGS 17.3): the gateway's installation list (UDS 0x710, else
     * TP2.0 0x1F), a functional `3E 00`, and each module resolved to a transport. Without a gateway list only the
     * UDS modules that answered are listed. TP2.0 modules are tried when read.
     */
    override suspend fun listModules(): List<ModuleSummary> =
        op { s ->
            val result = ModuleList.read(s)
            log(
                "vci   gateway: " + (result.gateway?.description ?: "none (${result.gatewayError})") +
                    "; ${result.modules.count { it.inGatewayList }} installed; " +
                    "${result.responders.size} UDS modules answered 3E 00",
            )
            result.modules.forEach { m ->
                log("vci   ${m.addressHex} ${m.name ?: "?"}: ${m.transport ?: "-"} (${m.transportSource})")
            }
            if (result.unknownResponders.isNotEmpty()) {
                log(
                    "vci   answered 3E 00, not in the lookup: ${result.unknownResponders.joinToString {
                        "%03X".format(
                            it,
                        )
                    }}",
                )
            }
            if (result.modules.isEmpty()) {
                throw VciException(
                    "no modules found (${result.gatewayError ?: "empty gateway list"})",
                )
            }
            transports.clear()
            result.modules.map { m ->
                m.transport?.let { transports[m.addressHex] = it }
                ModuleSummary(
                    address = m.addressHex,
                    name = m.name ?: "Unknown module",
                    transport = m.transport?.let(MockVehicleRepository::describe),
                    reachable = m.transport != null,
                    gatewayFault = m.hasFault,
                    partNumber = null,
                    softwareVersion = null,
                    systemName = null,
                    component = null,
                )
            }
        }

    /** VIN from the gateway, else the engine (both answer `22 F190` on the A6; the Passat's engine does). */
    override suspend fun readVin(): String? =
        op { s ->
            for (address in listOf(GATEWAY, ENGINE)) {
                val transport = transports["%02X".format(address)] ?: continue
                val vin =
                    runCatching {
                        s.openLink(transport).use { Diagnostics.readDid(it, DID_VIN).data }
                    }.getOrNull()?.let(IdentLabels::value)
                if (vin != null && vin.isNotBlank()) return@op vin
            }
            null
        }

    override suspend fun readModule(
        address: String,
        ident: Boolean,
        dtcs: Boolean,
    ): ModuleRead =
        op { s ->
            log("vci   -> $address read${if (ident) " identification" else ""}${if (dtcs) " faults" else ""}")
            s.openLink(transport(address)).use { link ->
                var result = ModuleRead()
                if (ident) {
                    result =
                        try {
                            result.copy(ident = readIdentOn(link, address))
                        } catch (e: VciException) {
                            result.copy(identError = e.message)
                        }
                }
                if (dtcs) {
                    result =
                        try {
                            result.copy(dtcs = readDtcsOn(link, address))
                        } catch (e: VciException) {
                            result.copy(dtcError = e.message)
                        }
                }
                result.identError?.let { log("vci   $address identification: $it") }
                result.dtcError?.let { log("vci   $address faults: $it") }
                result
            }
        }

    private fun readIdentOn(
        link: ComLink,
        address: String,
    ): List<IdentItem> {
        val uds = link.protocol == LinkProtocol.UDS
        if (uds) link.request(Uds.EXTENDED_SESSION)
        val values = Diagnostics.readIdent(link)
        if (uds && !link.stalled) link.request(Uds.DEFAULT_SESSION)
        val items =
            values
                .mapNotNull { v ->
                    v.data?.let { IdentItem(v.did, IdentLabels.label(v.did), IdentLabels.value(it)) }
                }.sortedBy { IdentLabels.sortKey(it.did) }
        if (items.isEmpty()) throw VciException("$address answered no identification (${values.firstOrNull()?.text})")
        return items
    }

    private fun readDtcsOn(
        link: ComLink,
        address: String,
    ): List<Dtc> {
        val report = Diagnostics.readDtcs(link)
        report.problems.forEach { log("vci   $address problem: $it") }
        // Every request failed: unknown, not "no faults".
        if (report.dtcs.isEmpty() && report.problems.isNotEmpty() && report.problems.size >= requestCount(address)) {
            throw VciException("faults not readable: ${report.problems.first()}")
        }
        log("vci   <- $address ${report.dtcs.size} fault(s)")
        return report.dtcs
    }

    private fun requestCount(address: String) = if (transports[address] is Transport.Tp20) 1 else 2

    /**
     * Checks ignition on / engine off on the VNCI itself right before sending, then sends the clear
     * **once** (never retried) and reads the faults again on the same channel.
     */
    override suspend fun clearDtcs(address: String): ClearReport =
        op { s ->
            val pre = Diagnostics.clearPreconditions(s)
            log(
                "vci   clear $address: ignition ${if (pre.ignitionOn) "on" else "OFF"}, battery ${pre.batteryMillivolts} mV",
            )
            when {
                !pre.ignitionOn -> {
                    ClearReport(ClearResult(false, "not sent: ignition is off"), null)
                }

                pre.engineProbablyRunning -> {
                    val volts = formatVolts(pre.batteryMillivolts)
                    ClearReport(ClearResult(false, "not sent: battery $volts, the engine seems to be running"), null)
                }

                else -> {
                    log("vci   -> $address CLEAR fault memory")
                    s.openLink(transport(address)).use { link ->
                        val result = Diagnostics.clearDtcs(link)
                        log("vci   <- $address ${result.detail}")
                        val after =
                            try {
                                readDtcsOn(link, address)
                            } catch (e: VciException) {
                                log("vci   $address faults after clearing: ${e.message}")
                                null
                            }
                        ClearReport(result, after)
                    }
                }
            }
        }

    private fun transport(address: String) =
        transports[address] ?: throw VciException("module $address is not reachable (no known transport)")

    /** Runs [block] on the IO dispatcher with the open session, one operation at a time. */
    private suspend fun <T> op(block: (VciSession) -> T): T =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                logFailure("operation") { block(session ?: throw VciException("not connected to the VNCI")) }
            }
        }

    companion object {
        private const val GATEWAY = 0x19
        private const val ENGINE = 0x01
        private const val DID_VIN = 0xF190
        private const val MAX_LOG_LINES = 5000
    }
}
