package com.mortefer.faultline.data

import android.content.Context
import com.mortefer.faultline.core.AddressBook
import com.mortefer.faultline.core.ClearResult
import com.mortefer.faultline.core.Dtc
import com.mortefer.faultline.core.DtcState
import com.mortefer.faultline.core.Evidence
import com.mortefer.faultline.core.LinkProtocol
import com.mortefer.faultline.core.Transport
import com.mortefer.faultline.core.hexToBytes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Demo data: the 2015 A6 C7.5 as captured on 2026-11-30 (`assets/demo/a6_c7.json`, made by
 * `tools/make_demo_fixture.py`, personal data redacted). Delays imitate the real VNCI.
 *
 * Clearing is simulated like the car behaved on 2026-12-01 (FINDINGS 14): 5F's UDS faults went (even the
 * active one); on the seat (KWP) the active fault (02095 Component Protection) came straight back and
 * the stored one went.
 */
class MockVehicleRepository(
    context: Context,
    asset: String = "demo/a6_c7.json",
) : VehicleRepository {
    private val json =
        JSONObject(
            context.assets
                .open(asset)
                .bufferedReader()
                .use { it.readText() },
        )
    private val modules: List<JSONObject> =
        json.getJSONArray("modules").let { arr -> (0 until arr.length()).map { arr.getJSONObject(it) } }
    private val dtcs: MutableMap<String, List<Dtc>> =
        modules
            .associate {
                it.getString("address") to parseDtcs(it)
            }.toMutableMap()

    override val sourceDescription = "Demo data: Audi A6 C7.5 (2015), recorded from the real car"

    private val logLines = MutableStateFlow<List<String>>(emptyList())
    override val log: StateFlow<List<String>> = logLines.asStateFlow()

    private fun log(line: String) {
        val time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss.SSS"))
        logLines.update { (it + "$time  $line").takeLast(2000) }
    }

    override suspend fun connect(): VciStatus {
        log("demo  connecting to ${json.getJSONObject("vci").getString("ssid")}")
        delay(900)
        log("lock  acquired; tls TLSv1.3 TLS_AES_256_GCM_SHA384")
        delay(400)
        return refreshStatus()
    }

    override suspend fun refreshStatus(): VciStatus {
        val vci = json.getJSONObject("vci")
        return VciStatus(
            ssid = vci.getString("ssid"),
            batteryMillivolts = vci.getLong("batteryMillivolts"),
            ignitionOn = vci.getBoolean("ignitionOn"),
            rssi = vci.optInt("rssi"),
        )
    }

    override suspend fun disconnect() {
        log("lock  released")
    }

    override suspend fun listModules(): List<ModuleSummary> {
        log("vci   -> gateway 22 2A 2A / 2A 26 / 2A 28; functional 3E 00")
        delay(1200)
        return modules.map { m ->
            val address = m.getString("address")
            val ident = identMap(m)
            // The demo car is the A6: its UDS modules are in ODIS's MLB address book, the rest are TP2.0.
            val entries = AddressBook.byAddress(AddressBook.VW, address.toInt(16))
            val known =
                entries.firstOrNull { it.evidence == Evidence.ODIS_LOG }
                    ?: entries.firstOrNull { it.transport is Transport.Tp20 }
                    ?: entries.firstOrNull()
            ModuleSummary(
                address = address,
                name = known?.name ?: "Unknown module",
                transport = if (m.getBoolean("reachable")) known?.transport?.let(::describe) else null,
                reachable = m.getBoolean("reachable"),
                gatewayFault = m.getBoolean("gatewayFault"),
                partNumber = ident[IdentLabels.PART_NUMBER],
                softwareVersion = ident[IdentLabels.SOFTWARE_VERSION],
                systemName = ident[IdentLabels.SYSTEM_NAME],
                component = ident[IdentLabels.COMPONENT],
            )
        }
    }

    /** The demo data has its VIN redacted. */
    override suspend fun readVin(): String? = null

    override suspend fun readModule(
        address: String,
        ident: Boolean,
        dtcs: Boolean,
    ) = ModuleRead(
        ident = if (ident) readIdent(address) else null,
        dtcs = if (dtcs) readDtcs(address) else null,
    )

    private suspend fun readIdent(address: String): List<IdentItem> {
        val m = module(address)
        log("vci   -> $address identification")
        delay(300 + 40L * m.getJSONArray("ident").length())
        return identMap(m)
            .map { (did, value) -> IdentItem(did, IdentLabels.label(did), value) }
            .sortedBy { IdentLabels.sortKey(it.did) }
    }

    private suspend fun readDtcs(address: String): List<Dtc> {
        log("vci   -> $address read faults")
        delay(if (address == "5F") 1500 else 250)
        return dtcs[address].orEmpty().also { log("vci   <- $address ${it.size} fault(s)") }
    }

    override suspend fun clearDtcs(address: String): ClearReport {
        log("vci   -> $address CLEAR fault memory")
        delay(if (address == "5F") 2200 else 400)
        dtcs[address] =
            dtcs[address].orEmpty().filter { d ->
                d.protocol == LinkProtocol.KWP_TP20 && d.state == DtcState.ACTIVE
            }
        log("vci   <- $address 54 (accepted)")
        return ClearReport(ClearResult(true, "accepted (demo)"), readDtcs(address))
    }

    private fun module(address: String) =
        modules.firstOrNull { it.getString("address") == address } ?: error("no module $address in demo data")

    private fun identMap(m: JSONObject): Map<Int, String> {
        val arr = m.getJSONArray("ident")
        return (0 until arr.length()).associate { i ->
            val item = arr.getJSONObject(i)
            item.getString("did").toInt(16) to IdentLabels.value(item.getString("hex").hexToBytes())
        }
    }

    private fun parseDtcs(m: JSONObject): List<Dtc> {
        val arr = m.getJSONArray("dtcs")
        return (0 until arr.length()).map { i ->
            val d = arr.getJSONObject(i)
            Dtc(LinkProtocol.valueOf(d.getString("protocol")), d.getString("code").toInt(16), d.getInt("status"))
        }
    }

    companion object {
        fun describe(t: Transport) =
            when (t) {
                is Transport.IsoTp -> "UDS $t"
                is Transport.Tp20 -> t.toString()
            }
    }
}
