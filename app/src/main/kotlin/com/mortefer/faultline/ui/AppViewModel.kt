package com.mortefer.faultline.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mortefer.faultline.core.ClearResult
import com.mortefer.faultline.core.Diagnostics
import com.mortefer.faultline.core.Dtc
import com.mortefer.faultline.data.AppSettings
import com.mortefer.faultline.data.Car
import com.mortefer.faultline.data.ClearEvent
import com.mortefer.faultline.data.ClearReport
import com.mortefer.faultline.data.ConnectionService
import com.mortefer.faultline.data.FaultDescriptions
import com.mortefer.faultline.data.GarageStore
import com.mortefer.faultline.data.IdentItem
import com.mortefer.faultline.data.IdentLabels
import com.mortefer.faultline.data.MockVehicleRepository
import com.mortefer.faultline.data.ModuleSummary
import com.mortefer.faultline.data.ScanRecord
import com.mortefer.faultline.data.Settings
import com.mortefer.faultline.data.VciStatus
import com.mortefer.faultline.data.VciVehicleRepository
import com.mortefer.faultline.data.VehicleRepository
import com.mortefer.faultline.data.formatVolts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

enum class Connection { DISCONNECTED, CONNECTING, CONNECTED, FAILED }

/** The clear flow for one module: confirm → running → result (faults before and after). */
data class ClearFlow(
    val address: String,
    val before: List<Dtc>,
    val running: Boolean = false,
    val result: ClearResult? = null,
    /** Faults read after clearing; null if that read failed. */
    val after: List<Dtc>? = null,
)

/** The saved scan being reviewed. */
data class Review(
    val carKey: String,
    val carName: String,
    val scanId: String,
    val startedAt: Long,
    val clears: List<ClearEvent>,
)

/** The scan being recorded into the Garage (saved after every read, see [AppViewModel.persist]). */
private data class Recording(
    val id: String,
    val carKey: String,
    val vin: String?,
    val defaultName: String,
    val startedAt: Long,
    val demo: Boolean,
    val clears: List<ClearEvent> = emptyList(),
)

data class UiState(
    val connection: Connection = Connection.DISCONNECTED,
    val error: String? = null,
    val vci: VciStatus? = null,
    val modules: List<ModuleSummary> = emptyList(),
    val modulesLoading: Boolean = false,
    /** "Read identification" of all modules is running. */
    val identLoading: Boolean = false,
    /** Faults per module address; absent = not read yet. */
    val dtcs: Map<String, List<Dtc>> = emptyMap(),
    val idents: Map<String, List<IdentItem>> = emptyMap(),
    /** Last read error per module address (removed by a successful read). */
    val moduleErrors: Map<String, String> = emptyMap(),
    /** Addresses with a read in progress. */
    val loading: Set<String> = emptySet(),
    val clear: ClearFlow? = null,
    val demo: Boolean = true,
    /** The car as named in the Garage, for searches; null if unknown (VIN not read). */
    val carName: String? = null,
    /** Set while a saved scan from the Garage is shown (read-only, no VNCI). */
    val review: Review? = null,
    /** The VNCI session was lost and reconnecting failed: the modules screen offers "Reconnect". */
    val connectionLost: Boolean = false,
) {
    val faultModules: List<ModuleSummary>
        get() = modules.filter { (dtcs[it.address]?.isNotEmpty()) ?: it.gatewayFault }

    fun module(address: String) = modules.firstOrNull { it.address == address }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val settingsStore = AppSettings(application)
    private val mutableSettings = MutableStateFlow(settingsStore.load())
    val settings: StateFlow<Settings> = mutableSettings.asStateFlow()

    private val repositoryFlow = MutableStateFlow(createRepository(mutableSettings.value.demo))
    private val repository: VehicleRepository get() = repositoryFlow.value

    private val mutableState = MutableStateFlow(UiState(demo = mutableSettings.value.demo))
    val state: StateFlow<UiState> = mutableState.asStateFlow()
    val log: StateFlow<List<String>> =
        repositoryFlow
            .flatMapLatest { it.log }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val sourceDescription: String get() = repository.sourceDescription

    private var backgroundScan: Job? = null
    private var statusPoll: Job? = null
    private var identScan: Job? = null

    private val garageStore = GarageStore(application)
    private val mutableGarage = MutableStateFlow<List<Car>>(emptyList())
    val garage: StateFlow<List<Car>> = mutableGarage.asStateFlow()
    private var recording: Recording? = null
    private val saveMutex = Mutex()

    /** Fault descriptions (owner's local table; empty in builds without it). Loaded in the background. */
    private val mutableFaultTexts = MutableStateFlow(FaultDescriptions.EMPTY)
    val faultTexts: StateFlow<FaultDescriptions> = mutableFaultTexts.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            mutableFaultTexts.value =
                runCatching { FaultDescriptions.load(getApplication()) }.getOrDefault(FaultDescriptions.EMPTY)
        }
    }

    private fun createRepository(demo: Boolean): VehicleRepository =
        if (demo) MockVehicleRepository(getApplication()) else VciVehicleRepository(getApplication(), settingsStore)

    // ------------------------------------------------------------------ settings

    /** Saves the settings; demo/real can only be switched while disconnected. */
    fun saveSettings(new: Settings) {
        val old = mutableSettings.value
        val applied = if (isConnected()) new.copy(demo = old.demo) else new
        settingsStore.save(applied)
        mutableSettings.value = applied
        if (applied.demo != old.demo) {
            repositoryFlow.value = createRepository(applied.demo)
            mutableState.value = UiState(demo = applied.demo)
        }
    }

    fun isConnected() =
        state.value.connection == Connection.CONNECTED || state.value.connection == Connection.CONNECTING

    // ------------------------------------------------------------------ connection

    fun connect() {
        if (state.value.connection == Connection.CONNECTING) return
        mutableState.update { it.copy(connection = Connection.CONNECTING, error = null) }
        viewModelScope.launch {
            try {
                val vci = repository.connect()
                mutableState.update { it.copy(connection = Connection.CONNECTED, vci = vci) }
                if (!state.value.demo) ConnectionService.start(getApplication())
                startStatusPoll()
                loadModules()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update {
                    it.copy(
                        connection = Connection.FAILED,
                        error = "${describe(e)}\n\nIf this keeps happening: $REPLUG_HINT",
                    )
                }
            }
        }
    }

    fun permissionDenied() {
        mutableState.update {
            it.copy(
                connection = Connection.FAILED,
                error =
                    "The \"local network\" permission is needed to talk to the VNCI. " +
                        "Allow it when asked, or in Android settings → Apps → Faultline → Permissions.",
            )
        }
    }

    fun disconnect() {
        identScan?.cancel()
        persist()
        recording = null
        backgroundScan?.cancel()
        statusPoll?.cancel()
        ConnectionService.stop(getApplication())
        val repo = repository
        viewModelScope.launch { runCatching { repo.disconnect() } }
        mutableState.value = UiState(demo = mutableSettings.value.demo)
    }

    /**
     * Battery / ignition every few seconds: keeps the clear check current and notices a lost connection, which is
     * then reconnected ([reconnectWithRetries]). If that fails the poll stops and the user gets "Reconnect".
     */
    private fun startStatusPoll(reconnectFirst: Boolean = false) {
        statusPoll?.cancel()
        statusPoll =
            viewModelScope.launch {
                if (reconnectFirst && !reconnectWithRetries("reconnect requested")) return@launch
                while (true) {
                    delay(STATUS_POLL_MS)
                    if (state.value.clear?.running == true) continue
                    try {
                        val vci = repository.refreshStatus()
                        mutableState.update { it.copy(vci = vci, error = null) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (state.value.demo) {
                            mutableState.update { it.copy(error = "VNCI not responding (${describe(e)})") }
                        } else if (!reconnectWithRetries(describe(e))) {
                            return@launch
                        }
                    }
                }
            }
    }

    /** The "Reconnect" button after automatic reconnecting gave up. */
    fun reconnect() {
        if (state.value.review != null || !isConnected()) return
        startStatusPoll(reconnectFirst = true)
    }

    /**
     * New VNCI session after a lost one (FINDINGS 18), keeping modules and faults: first on the WiFi network still
     * held, then joining it again. True on success.
     */
    private suspend fun reconnectWithRetries(cause: String): Boolean {
        var last = cause
        for (attempt in 1..RECONNECT_ATTEMPTS) {
            mutableState.update {
                it.copy(error = "Connection to the VNCI lost ($last). Reconnecting ($attempt/$RECONNECT_ATTEMPTS)…")
            }
            try {
                val vci = repository.reconnect(reuseNetwork = attempt == 1)
                mutableState.update { it.copy(vci = vci, error = null, connectionLost = false) }
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = describe(e)
                delay(RECONNECT_DELAY_MS)
            }
        }
        mutableState.update {
            it.copy(
                connectionLost = true,
                error = "Connection to the VNCI lost ($last). Tap Reconnect. If that fails: $REPLUG_HINT",
            )
        }
        return false
    }

    // ------------------------------------------------------------------ reads

    /** Module list, then faults and identification of every reachable module in the background. */
    fun loadModules() {
        if (state.value.review != null) return
        // Close the previous scan's Garage entry before its reads are cancelled (a new entry starts below).
        persist()
        recording = null
        backgroundScan?.cancel()
        mutableState.update {
            it.copy(
                modulesLoading = true,
                dtcs = emptyMap(),
                moduleErrors = emptyMap(),
                error = null,
            )
        }
        backgroundScan =
            viewModelScope.launch {
                val modules =
                    try {
                        repository.listModules()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        mutableState.update { it.copy(modulesLoading = false, error = "Module list: ${describe(e)}") }
                        return@launch
                    }
                mutableState.update { it.copy(modules = withIdent(modules, it.idents), modulesLoading = false) }
                startRecording()
                val withIdent = mutableSettings.value.identDuringScan
                for (m in modules.filter { it.reachable }) {
                    readModule(m.address, ident = withIdent && m.address !in state.value.idents, dtcs = true)
                }
                persist()
            }
    }

    /** Identification of every reachable module that has none yet (the "Read identification" button). */
    fun readAllIdent() {
        if (state.value.review != null || identScan?.isActive == true) return
        identScan =
            viewModelScope.launch {
                mutableState.update { it.copy(identLoading = true) }
                try {
                    for (m in state.value.modules.filter { it.reachable && it.address !in state.value.idents }) {
                        readModule(m.address, ident = true, dtcs = false)
                    }
                } finally {
                    mutableState.update { it.copy(identLoading = false) }
                }
            }
    }

    /** Faults and identification for the detail screen (cached reads are reused). */
    fun openModule(address: String) {
        viewModelScope.launch {
            readModule(address, ident = address !in state.value.idents, dtcs = address !in state.value.dtcs)
        }
    }

    fun refreshDtcs(address: String) {
        viewModelScope.launch {
            readModule(address, ident = address !in state.value.idents, dtcs = true)
        }
    }

    /**
     * Reads one module on one channel (see [VehicleRepository.readModule]) and stores what came back.
     * Failures are recorded for that module instead of ending the scan.
     */
    private suspend fun readModule(
        address: String,
        ident: Boolean,
        dtcs: Boolean,
    ) {
        if (!ident && !dtcs) return
        if (state.value.review != null || state.value.module(address)?.reachable == false) return
        mutableState.update { it.copy(loading = it.loading + address) }
        try {
            val r = repository.readModule(address, ident, dtcs)
            val error =
                listOfNotNull(r.identError?.let { "Identification: $it" }, r.dtcError?.let { "Faults: $it" })
                    .joinToString("\n")
            mutableState.update { st ->
                var next = st
                r.ident?.let {
                    val idents = next.idents + (address to it)
                    next = next.copy(idents = idents, modules = withIdent(next.modules, idents))
                }
                r.dtcs?.let { next = next.copy(dtcs = next.dtcs + (address to it)) }
                next.copy(
                    moduleErrors =
                        if (error.isEmpty()) {
                            next.moduleErrors - address
                        } else {
                            next.moduleErrors +
                                (address to error)
                        },
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mutableState.update { it.copy(moduleErrors = it.moduleErrors + (address to describe(e))) }
        } finally {
            mutableState.update { it.copy(loading = it.loading - address) }
            persist()
        }
    }

    /** Fills part number etc. of the list rows from the identification read so far. */
    private fun withIdent(
        modules: List<ModuleSummary>,
        idents: Map<String, List<IdentItem>>,
    ) = modules.map { m ->
        val ident = idents[m.address]?.associate { it.did to it.value } ?: return@map m
        m.copy(
            partNumber = ident[IdentLabels.PART_NUMBER] ?: m.partNumber,
            softwareVersion = ident[IdentLabels.SOFTWARE_VERSION] ?: m.softwareVersion,
            systemName = ident[IdentLabels.SYSTEM_NAME] ?: m.systemName,
            component = ident[IdentLabels.COMPONENT] ?: m.component,
        )
    }

    // ------------------------------------------------------------------ clear

    /** Why clearing is not allowed right now (CLAUDE.md: ignition on, engine off), or null. */
    fun clearBlocker(): String? {
        if (state.value.review != null) return "Saved scan: connect to the car to clear faults."
        val vci = state.value.vci ?: return "Not connected"
        if (!vci.ignitionOn) return "Ignition is off. Switch it on, engine off."
        if (vci.batteryMillivolts > Diagnostics.ENGINE_RUNNING_MILLIVOLTS) {
            return "Battery ${formatVolts(
                vci.batteryMillivolts,
            )}: the engine seems to be running. Switch it off (ignition on)."
        }
        return null
    }

    fun startClear(address: String) {
        mutableState.update { it.copy(clear = ClearFlow(address, it.dtcs[address].orEmpty())) }
        // Fresh battery / ignition for the confirm dialog's check.
        viewModelScope.launch {
            runCatching { repository.refreshStatus() }.onSuccess { vci -> mutableState.update { it.copy(vci = vci) } }
        }
    }

    fun confirmClear() {
        val flow = state.value.clear ?: return
        if (flow.running || flow.result != null) return
        mutableState.update { it.copy(clear = flow.copy(running = true)) }
        viewModelScope.launch {
            val report =
                try {
                    repository.clearDtcs(flow.address)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ClearReport(ClearResult(false, "error: ${describe(e)}"), null)
                }
            val result = report.result
            val after = report.after
            mutableState.update {
                it.copy(
                    clear = flow.copy(running = false, result = result, after = after),
                    dtcs = if (after != null) it.dtcs + (flow.address to after) else it.dtcs - flow.address,
                )
            }
            recording =
                recording?.let { r ->
                    r.copy(
                        clears =
                            r.clears +
                                ClearEvent(
                                    flow.address,
                                    System.currentTimeMillis(),
                                    result.accepted,
                                    result.detail,
                                    flow.before,
                                    after,
                                ),
                    )
                }
            persist()
        }
    }

    fun dismissClear() {
        mutableState.update { it.copy(clear = null) }
    }

    // ------------------------------------------------------------------ garage

    /** Reads the VIN and starts a new Garage entry for this scan. */
    private suspend fun startRecording() {
        val demo = state.value.demo
        val vin =
            try {
                repository.readVin()?.trim()?.uppercase()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        val now = System.currentTimeMillis()
        val key = GarageStore.carKey(vin, demo)
        val name = withContext(Dispatchers.IO) { garageStore.carName(key) } ?: GarageStore.defaultName(vin, demo)
        mutableState.update { it.copy(carName = GarageStore.searchName(key, name)) }
        recording =
            Recording(
                id = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")),
                carKey = GarageStore.carKey(vin, demo),
                vin = vin,
                defaultName = GarageStore.defaultName(vin, demo),
                startedAt = now,
                demo = demo,
            )
        persist()
    }

    /** Saves the scan being recorded (whole snapshot, overwriting the previous save of the same scan). */
    private fun persist() {
        val r = recording ?: return
        val s = state.value
        if (s.review != null) return
        val record =
            ScanRecord(
                id = r.id,
                carKey = r.carKey,
                vin = r.vin,
                startedAt = r.startedAt,
                updatedAt = System.currentTimeMillis(),
                demo = r.demo,
                vci = s.vci,
                modules = s.modules,
                dtcs = s.dtcs,
                idents = s.idents,
                moduleErrors = s.moduleErrors,
                clears = r.clears,
                logFile = repository.logFile,
            )
        viewModelScope.launch(Dispatchers.IO) {
            saveMutex.withLock { runCatching { garageStore.save(record, r.defaultName) } }
        }
    }

    fun loadGarage() {
        viewModelScope.launch {
            mutableGarage.value = withContext(Dispatchers.IO) { saveMutex.withLock { garageStore.cars() } }
        }
    }

    fun renameCar(
        carKey: String,
        name: String,
    ) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            saveMutex.withLock { runCatching { garageStore.rename(carKey, name) } }
            loadGarage()
        }
    }

    fun deleteCar(carKey: String) {
        viewModelScope.launch(Dispatchers.IO) {
            saveMutex.withLock { garageStore.deleteCar(carKey) }
            loadGarage()
        }
    }

    fun deleteScan(
        carKey: String,
        scanId: String,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            saveMutex.withLock { garageStore.deleteScan(carKey, scanId) }
            loadGarage()
        }
    }

    /** Shows a saved scan in the normal screens, read-only. Only while not connected. */
    fun openSavedScan(
        car: Car,
        scan: ScanRecord,
    ) {
        if (isConnected()) return
        mutableState.value =
            UiState(
                vci = scan.vci,
                modules = scan.modules,
                dtcs = scan.dtcs,
                idents = scan.idents,
                moduleErrors = scan.moduleErrors,
                demo = state.value.demo,
                review = Review(car.key, car.name, scan.id, scan.startedAt, scan.clears),
                carName = GarageStore.searchName(car.key, car.name),
            )
    }

    fun closeReview() {
        if (state.value.review != null) mutableState.value = UiState(demo = mutableSettings.value.demo)
    }

    override fun onCleared() {
        // The view model's scope is already cancelled: release the VNCI lock on a plain thread.
        ConnectionService.stop(getApplication())
        val repo = repository
        Thread { runBlocking { runCatching { repo.disconnect() } } }.start()
    }

    private fun describe(e: Exception) = e.message ?: e.javaClass.simpleName

    companion object {
        private const val STATUS_POLL_MS = 5_000L
        private const val RECONNECT_ATTEMPTS = 3
        private const val RECONNECT_DELAY_MS = 2_000L
        private const val REPLUG_HINT = "Unplug the VNCI, plug it back in, wait for its WiFi, then connect again."
    }
}
