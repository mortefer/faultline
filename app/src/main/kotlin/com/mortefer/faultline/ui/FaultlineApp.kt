package com.mortefer.faultline.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.mortefer.faultline.ui.screens.CarScreen
import com.mortefer.faultline.ui.screens.ConnectScreen
import com.mortefer.faultline.ui.screens.GarageScreen
import com.mortefer.faultline.ui.screens.LogScreen
import com.mortefer.faultline.ui.screens.ModuleDetailScreen
import com.mortefer.faultline.ui.screens.ModulesScreen
import com.mortefer.faultline.ui.screens.SettingsScreen

/** First API level that enforces ACCESS_LOCAL_NETWORK. */
private const val API_LOCAL_NETWORK_PERMISSION = 37

private object Routes {
    const val CONNECT = "connect"
    const val MODULES = "modules"
    const val MODULE = "module/{address}"
    const val SETTINGS = "settings"
    const val LOG = "log"
    const val GARAGE = "garage"
    const val CAR = "garage/{car}"

    fun car(key: String) = "garage/$key"

    fun module(address: String) = "module/$address"
}

@Composable
fun FaultlineApp(vm: AppViewModel = viewModel()) {
    val nav = rememberNavController()
    val state by vm.state.collectAsStateWithLifecycle()
    val log by vm.log.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Android 17 (API 37) blocks local-network connections without ACCESS_LOCAL_NETWORK: ask before connecting.
    val localNetwork =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) vm.connect() else vm.permissionDenied()
        }
    val connect = {
        val needed =
            !state.demo &&
                Build.VERSION.SDK_INT >= API_LOCAL_NETWORK_PERMISSION &&
                context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) !=
                PackageManager.PERMISSION_GRANTED
        if (needed) localNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) else vm.connect()
    }

    NavHost(navController = nav, startDestination = Routes.CONNECT) {
        composable(Routes.CONNECT) {
            LaunchedEffect(state.connection) {
                if (state.connection == Connection.CONNECTED) {
                    nav.navigate(Routes.MODULES) { popUpTo(Routes.CONNECT) { inclusive = true } }
                }
            }
            ConnectScreen(
                state = state,
                sourceDescription = vm.sourceDescription,
                onConnect = connect,
                onSettings = { nav.navigate(Routes.SETTINGS) },
                onGarage = { nav.navigate(Routes.GARAGE) },
            )
        }
        composable(Routes.GARAGE) {
            LaunchedEffect(Unit) { vm.loadGarage() }
            val cars by vm.garage.collectAsStateWithLifecycle()
            GarageScreen(cars = cars, onOpenCar = { nav.navigate(Routes.car(it)) }, onBack = { nav.popBackStack() })
        }
        composable(Routes.CAR) { entry ->
            val key = entry.arguments?.getString("car").orEmpty()
            val cars by vm.garage.collectAsStateWithLifecycle()
            val car = cars.firstOrNull { it.key == key }
            CarScreen(
                car = car,
                onOpenScan = { scan ->
                    car?.let { vm.openSavedScan(it, scan) }
                    nav.navigate(Routes.MODULES)
                },
                onRename = { vm.renameCar(key, it) },
                onDeleteCar = {
                    vm.deleteCar(key)
                    nav.popBackStack()
                },
                onDeleteScan = { vm.deleteScan(key, it.id) },
                onBack = { nav.popBackStack() },
            )
        }
        composable(Routes.MODULES) {
            val closeReview = {
                vm.closeReview()
                nav.popBackStack()
            }
            BackHandler(enabled = state.review != null) { closeReview() }
            ModulesScreen(
                state = state,
                onOpen = { nav.navigate(Routes.module(it)) },
                onRefresh = vm::loadModules,
                onReadIdent = vm::readAllIdent,
                onReconnect = vm::reconnect,
                onSettings = { nav.navigate(Routes.SETTINGS) },
                onLog = { nav.navigate(Routes.LOG) },
                onDisconnect = {
                    if (state.review != null) {
                        closeReview()
                    } else {
                        vm.disconnect()
                        nav.navigate(Routes.CONNECT) { popUpTo(0) }
                    }
                },
            )
        }
        composable(Routes.MODULE) { entry ->
            val address = entry.arguments?.getString("address").orEmpty()
            LaunchedEffect(address) { vm.openModule(address) }
            val faultTexts by vm.faultTexts.collectAsStateWithLifecycle()
            ModuleDetailScreen(
                state = state,
                address = address,
                clearBlocker = vm.clearBlocker(),
                faultTexts = faultTexts,
                onBack = { nav.popBackStack() },
                onRefresh = { vm.refreshDtcs(address) },
                onStartClear = { vm.startClear(address) },
                onConfirmClear = vm::confirmClear,
                onDismissClear = vm::dismissClear,
            )
        }
        composable(Routes.SETTINGS) {
            val settings by vm.settings.collectAsStateWithLifecycle()
            SettingsScreen(
                settings = settings,
                connected = vm.isConnected(),
                onSave = vm::saveSettings,
                onBack = { nav.popBackStack() },
            )
        }
        composable(Routes.LOG) {
            LogScreen(
                lines = log,
                onBack = { nav.popBackStack() },
                onShare = {
                    val send =
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Faultline log")
                            putExtra(Intent.EXTRA_TEXT, log.joinToString("\n"))
                        }
                    context.startActivity(Intent.createChooser(send, "Share log"))
                },
            )
        }
    }
}
