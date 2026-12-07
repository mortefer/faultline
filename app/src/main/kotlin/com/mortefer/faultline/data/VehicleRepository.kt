package com.mortefer.faultline.data

import com.mortefer.faultline.core.ClearResult
import com.mortefer.faultline.core.Dtc
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/** What the VNCI reports about itself and the car's power state. */
data class VciStatus(
    val ssid: String,
    val batteryMillivolts: Long,
    val ignitionOn: Boolean,
    val rssi: Int?,
)

/** Battery voltage for display and logs: two decimals and always a dot ("12.45 V"), whatever the phone's locale. */
fun formatVolts(millivolts: Long): String = String.format(Locale.ROOT, "%.2f V", millivolts / 1000.0)

/** One line of a module's identification, already labelled for display. */
data class IdentItem(
    val did: Int,
    val label: String,
    val value: String,
)

/** A module as the list shows it. */
data class ModuleSummary(
    /** Diagnostic address, e.g. "17". */
    val address: String,
    val name: String,
    /** "UDS 714/77E" or "TP2.0 26"; null if not reachable yet. */
    val transport: String?,
    val reachable: Boolean,
    /** Gateway's "has fault" flag (known before the faults are read). */
    val gatewayFault: Boolean,
    val partNumber: String?,
    val softwareVersion: String?,
    val systemName: String?,
    val component: String?,
)

/**
 * Everything the screens need from a car. Two implementations: [MockVehicleRepository] (demo data
 * from a real capture) and, later, one backed by `:core` talking to the VNCI.
 */
interface VehicleRepository {
    /** Human-readable description of where the data comes from (shown in demo mode). */
    val sourceDescription: String

    /** Wire / event log lines for the log screen. */
    val log: StateFlow<List<String>>

    /** File name of this session's traffic log in `files/logs/` (see [SessionLog]); null if none. */
    val logFile: String? get() = null

    suspend fun connect(): VciStatus

    /**
     * Opens a new VNCI session after the old one was lost, keeping the module list and the session log.
     * [reuseNetwork]: try the WiFi network still held before asking Android for it again.
     */
    suspend fun reconnect(reuseNetwork: Boolean): VciStatus = connect()

    suspend fun refreshStatus(): VciStatus

    suspend fun disconnect()

    suspend fun listModules(): List<ModuleSummary>

    /** The car's VIN (`22 F190`), or null if not readable. Identifies the car in the Garage. */
    suspend fun readVin(): String?

    /**
     * Reads one module on a single channel (open → identification → faults → close, like ODIS).
     * Each part that fails is reported in [ModuleRead] instead of failing the whole read.
     */
    suspend fun readModule(
        address: String,
        ident: Boolean,
        dtcs: Boolean,
    ): ModuleRead

    /** Clears once (never retried) and reads the faults again on the same channel. */
    suspend fun clearDtcs(address: String): ClearReport
}

/** Result of [VehicleRepository.readModule]; null = not requested or failed (see the error). */
data class ModuleRead(
    val ident: List<IdentItem>? = null,
    val identError: String? = null,
    val dtcs: List<Dtc>? = null,
    val dtcError: String? = null,
)

/** Result of a clear and of reading the faults right after it ([after] null if that read failed). */
data class ClearReport(
    val result: ClearResult,
    val after: List<Dtc>?,
)
