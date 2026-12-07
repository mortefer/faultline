package com.mortefer.faultline.data

import android.content.Context
import com.mortefer.faultline.core.Dtc
import com.mortefer.faultline.core.LinkProtocol
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One DTC clear as it happened: what was there, what the module answered, what came back. */
data class ClearEvent(
    val address: String,
    val at: Long,
    val accepted: Boolean,
    val detail: String,
    val before: List<Dtc>,
    /** Null if the faults could not be read again. */
    val after: List<Dtc>?,
)

/** A complete scan as stored in the Garage (one JSON file). */
data class ScanRecord(
    /** `yyyyMMdd-HHmmss` of the start; also the file name. */
    val id: String,
    val carKey: String,
    val vin: String?,
    val startedAt: Long,
    val updatedAt: Long,
    val demo: Boolean,
    val vci: VciStatus?,
    val modules: List<ModuleSummary>,
    val dtcs: Map<String, List<Dtc>>,
    val idents: Map<String, List<IdentItem>>,
    val moduleErrors: Map<String, String>,
    val clears: List<ClearEvent>,
    /** The session's traffic log in `files/logs/`. */
    val logFile: String?,
) {
    val faultModuleCount: Int get() = modules.count { dtcs[it.address]?.isNotEmpty() ?: it.gatewayFault }
    val faultCount: Int get() = dtcs.values.sumOf { it.size }
}

data class Car(
    val key: String,
    val vin: String?,
    val name: String,
    /** Newest first. */
    val scans: List<ScanRecord>,
)

/** VIN → make and model year, for a default car name. */
object Vin {
    fun isValid(vin: String?) = vin != null && vin.length == 17 && vin.all { it.isLetterOrDigit() }

    private fun make(vin: String) =
        when (vin.take(3)) {
            "WAU", "WA1", "TRU", "WUA" -> "Audi"
            "WVW", "WV1", "WV2", "WVG", "1VW", "3VW" -> "Volkswagen"
            "TMB" -> "Škoda"
            "VSS" -> "SEAT"
            else -> null
        }

    /** 10th character; A = 2010 … Y = 2030 (I, O, Q, U, Z are not used). */
    private fun modelYear(vin: String): Int? {
        val index = "ABCDEFGHJKLMNPRSTVWXY".indexOf(vin[9])
        return if (index >= 0) 2010 + index else null
    }

    /** E.g. "Audi 4G 2015": make, VAG model code (characters 7–8), model year. */
    fun defaultName(vin: String): String {
        val make = make(vin)
        val modelCode = if (make != null) vin.substring(6, 8) else null
        return listOfNotNull(make ?: "Car", modelCode, modelYear(vin)?.toString()).joinToString(" ")
    }
}

/**
 * The Garage: `files/garage/<car key>/car.json` (VIN, name) and `.../scans/<scan id>.json`.
 * App-private storage only; the VIN never leaves the phone.
 */
class GarageStore(
    context: Context,
) {
    private val root = File(context.applicationContext.filesDir, "garage")

    @Synchronized
    fun cars(): List<Car> =
        root
            .listFiles { f -> f.isDirectory }
            .orEmpty()
            .mapNotNull { dir -> runCatching { car(dir) }.getOrNull() }
            .sortedByDescending { it.scans.firstOrNull()?.startedAt ?: 0L }

    private fun car(dir: File): Car {
        val info = JSONObject(File(dir, CAR_FILE).readText())
        val scans =
            File(dir, SCANS_DIR)
                .listFiles { f -> f.name.endsWith(".json") }
                .orEmpty()
                .mapNotNull { runCatching { scanFromJson(JSONObject(it.readText())) }.getOrNull() }
                .sortedByDescending { it.startedAt }
        return Car(dir.name, info.optString("vin").ifEmpty { null }, info.getString("name"), scans)
    }

    @Synchronized
    fun scan(
        carKey: String,
        id: String,
    ): ScanRecord? =
        runCatching {
            scanFromJson(JSONObject(File(File(File(root, carKey), SCANS_DIR), "$id.json").readText()))
        }.getOrNull()

    /** Writes [scan]; creates the car with [defaultName] if it is new. */
    @Synchronized
    fun save(
        scan: ScanRecord,
        defaultName: String,
    ) {
        val dir = File(root, scan.carKey)
        val scans = File(dir, SCANS_DIR).apply { mkdirs() }
        val carFile = File(dir, CAR_FILE)
        if (!carFile.exists()) {
            carFile.writeText(JSONObject().put("vin", scan.vin ?: "").put("name", defaultName).toString(2))
        }
        val tmp = File(scans, "${scan.id}.json.tmp")
        tmp.writeText(scanToJson(scan).toString())
        tmp.renameTo(File(scans, "${scan.id}.json"))
    }

    /** The car's saved name, or null if the car is new. */
    @Synchronized
    fun carName(carKey: String): String? =
        runCatching { JSONObject(File(File(root, carKey), CAR_FILE).readText()).getString("name") }.getOrNull()

    @Synchronized
    fun rename(
        carKey: String,
        name: String,
    ) {
        val file = File(File(root, carKey), CAR_FILE)
        val info = JSONObject(file.readText()).put("name", name.trim())
        file.writeText(info.toString(2))
    }

    @Synchronized
    fun deleteCar(carKey: String) {
        File(root, carKey).deleteRecursively()
    }

    @Synchronized
    fun deleteScan(
        carKey: String,
        id: String,
    ) {
        File(File(File(root, carKey), SCANS_DIR), "$id.json").delete()
    }

    companion object {
        private const val CAR_FILE = "car.json"
        private const val SCANS_DIR = "scans"
        private const val FORMAT = 1

        /** Directory-safe key: the VIN, or a fixed key for the demo / an unread VIN. */
        fun carKey(
            vin: String?,
            demo: Boolean,
        ) = when {
            demo -> "demo"
            Vin.isValid(vin) -> vin!!.uppercase()
            else -> "unknown"
        }

        /** Car name for web searches: the Garage name; the demo is the A6; nothing for an unknown car. */
        fun searchName(
            carKey: String,
            name: String,
        ) = when (carKey) {
            "demo" -> "Audi A6 C7.5"
            "unknown" -> null
            else -> name
        }

        fun defaultName(
            vin: String?,
            demo: Boolean,
        ) = when {
            demo -> "Demo: Audi A6 C7.5 (recorded data)"
            Vin.isValid(vin) -> Vin.defaultName(vin!!.uppercase())
            else -> "Unknown car (VIN not read)"
        }

        // ------------------------------------------------------------------ JSON

        private fun dtcToJson(d: Dtc) =
            JSONObject().put("protocol", d.protocol.name).put("code", d.code).put("status", d.status)

        private fun dtcFromJson(o: JSONObject) =
            Dtc(LinkProtocol.valueOf(o.getString("protocol")), o.getInt("code"), o.getInt("status"))

        private fun dtcsToJson(list: List<Dtc>) = JSONArray().apply { list.forEach { put(dtcToJson(it)) } }

        private fun dtcsFromJson(a: JSONArray) = (0 until a.length()).map { dtcFromJson(a.getJSONObject(it)) }

        private fun JSONObject.str(name: String): String? = if (isNull(name) || !has(name)) null else getString(name)

        fun scanToJson(s: ScanRecord): JSONObject {
            val modules = JSONArray()
            for (m in s.modules) {
                val o =
                    JSONObject()
                        .put("address", m.address)
                        .put("name", m.name)
                        .put("transport", m.transport ?: JSONObject.NULL)
                        .put("reachable", m.reachable)
                        .put("gatewayFault", m.gatewayFault)
                        .put("error", s.moduleErrors[m.address] ?: JSONObject.NULL)
                s.idents[m.address]?.let { items ->
                    o.put(
                        "ident",
                        JSONArray().apply {
                            items.forEach {
                                put(
                                    JSONObject().put("did", it.did).put("label", it.label).put("value", it.value),
                                )
                            }
                        },
                    )
                }
                s.dtcs[m.address]?.let { o.put("dtcs", dtcsToJson(it)) }
                modules.put(o)
            }
            val clears = JSONArray()
            for (c in s.clears) {
                clears.put(
                    JSONObject()
                        .put("address", c.address)
                        .put("at", c.at)
                        .put("accepted", c.accepted)
                        .put("detail", c.detail)
                        .put("before", dtcsToJson(c.before))
                        .put("after", c.after?.let(::dtcsToJson) ?: JSONObject.NULL),
                )
            }
            return JSONObject()
                .put("format", FORMAT)
                .put("id", s.id)
                .put("carKey", s.carKey)
                .put("vin", s.vin ?: JSONObject.NULL)
                .put("startedAt", s.startedAt)
                .put("updatedAt", s.updatedAt)
                .put("demo", s.demo)
                .put("logFile", s.logFile ?: JSONObject.NULL)
                .put(
                    "vci",
                    s.vci?.let {
                        JSONObject()
                            .put("ssid", it.ssid)
                            .put("batteryMillivolts", it.batteryMillivolts)
                            .put("ignitionOn", it.ignitionOn)
                            .put("rssi", it.rssi ?: JSONObject.NULL)
                    } ?: JSONObject.NULL,
                ).put("modules", modules)
                .put("clears", clears)
        }

        fun scanFromJson(o: JSONObject): ScanRecord {
            val modules = mutableListOf<ModuleSummary>()
            val dtcs = mutableMapOf<String, List<Dtc>>()
            val idents = mutableMapOf<String, List<IdentItem>>()
            val errors = mutableMapOf<String, String>()
            val arr = o.getJSONArray("modules")
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                val address = m.getString("address")
                val ident =
                    m.optJSONArray("ident")?.let { a ->
                        (0 until a.length()).map {
                            val item = a.getJSONObject(it)
                            IdentItem(item.getInt("did"), item.getString("label"), item.getString("value"))
                        }
                    }
                val byDid = ident?.associate { it.did to it.value }.orEmpty()
                modules +=
                    ModuleSummary(
                        address = address,
                        name = m.getString("name"),
                        transport = m.str("transport"),
                        reachable = m.getBoolean("reachable"),
                        gatewayFault = m.getBoolean("gatewayFault"),
                        partNumber = byDid[IdentLabels.PART_NUMBER],
                        softwareVersion = byDid[IdentLabels.SOFTWARE_VERSION],
                        systemName = byDid[IdentLabels.SYSTEM_NAME],
                        component = byDid[IdentLabels.COMPONENT],
                    )
                ident?.let { idents[address] = it }
                m.optJSONArray("dtcs")?.let { dtcs[address] = dtcsFromJson(it) }
                m.str("error")?.let { errors[address] = it }
            }
            val clears =
                o.optJSONArray("clears")?.let { a ->
                    (0 until a.length()).map {
                        val c = a.getJSONObject(it)
                        ClearEvent(
                            address = c.getString("address"),
                            at = c.getLong("at"),
                            accepted = c.getBoolean("accepted"),
                            detail = c.getString("detail"),
                            before = dtcsFromJson(c.getJSONArray("before")),
                            after = c.optJSONArray("after")?.let(::dtcsFromJson),
                        )
                    }
                } ?: emptyList()
            val vci =
                o.optJSONObject("vci")?.let {
                    VciStatus(
                        ssid = it.getString("ssid"),
                        batteryMillivolts = it.getLong("batteryMillivolts"),
                        ignitionOn = it.getBoolean("ignitionOn"),
                        rssi = if (it.isNull("rssi")) null else it.getInt("rssi"),
                    )
                }
            return ScanRecord(
                id = o.getString("id"),
                carKey = o.getString("carKey"),
                vin = o.str("vin"),
                startedAt = o.getLong("startedAt"),
                updatedAt = o.getLong("updatedAt"),
                demo = o.getBoolean("demo"),
                vci = vci,
                modules = modules,
                dtcs = dtcs,
                idents = idents,
                moduleErrors = errors,
                clears = clears,
                logFile = o.str("logFile"),
            )
        }
    }
}
