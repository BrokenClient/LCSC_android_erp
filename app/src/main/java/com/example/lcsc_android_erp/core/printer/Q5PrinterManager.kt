package com.example.lcsc_android_erp.core.printer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.graphics.Bitmap
import com.example.lcsc_android_erp.R
import com.example.lcsc_android_erp.core.datastore.UserPreferences
import com.example.lcsc_android_erp.core.datastore.UserPreferencesRepository
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BondedPrinter(
    val name: String,
    val address: String,
)

enum class PrinterConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
}

data class Q5PrinterState(
    val bluetoothAvailable: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val bondedPrinters: List<BondedPrinter> = emptyList(),
    val connectionState: PrinterConnectionState = PrinterConnectionState.DISCONNECTED,
    val connectionSummary: String = "",
    val connectedAddress: String? = null,
    val connectedName: String? = null,
    val activeDriver: PrinterDriverType? = null,
    val activeModelSpec: PrinterModelSpec? = null,
    val deviceInfo: Q5DeviceInfo? = null,
    val hmT260LStatus: HmT260LStatus? = null,
    val isPrinting: Boolean = false,
)

class Q5PrinterManager(
    private val appContext: Context,
    private val userPreferencesRepository: UserPreferencesRepository? = null,
) {
    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        appContext.getSystemService(BluetoothManager::class.java)?.adapter
    }
    val catalogModels: List<PrinterModelSpec> by lazy {
        PrinterCatalog.load(appContext)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(
        Q5PrinterState(
            bluetoothAvailable = bluetoothAdapter != null,
            bluetoothEnabled = bluetoothAdapter?.isEnabled == true,
            connectionSummary = appContext.getString(R.string.printer_status_idle)
        )
    )
    val state: StateFlow<Q5PrinterState> = _state.asStateFlow()

    @Volatile
    private var currentPreferences: UserPreferences = UserPreferences()

    @Volatile
    private var activeModelSpec: PrinterModelSpec = PrinterCatalog.DELI_Q5

    @Volatile
    private var awaitingPoliStatus: Boolean = false

    @Volatile
    private var receiveBuffer = ByteArray(0)

    @Volatile
    private var client: Q5BluetoothClient? = null

    init {
        userPreferencesRepository?.let { repository ->
            scope.launch {
                repository.preferences.collect { preferences ->
                    val previousType = currentPreferences.printerType
                    currentPreferences = preferences
                    if (previousType != preferences.printerType &&
                        _state.value.connectionState == PrinterConnectionState.CONNECTED
                    ) {
                        val updatedSpec = resolveModelSpec(
                            models = catalogModels,
                            printerType = preferences.printerType,
                            deviceName = _state.value.connectedName
                        )
                        activeModelSpec = updatedSpec
                        _state.update {
                            it.copy(
                                activeModelSpec = updatedSpec,
                                activeDriver = driverTypeForProtocol(updatedSpec.protocol)
                            )
                        }
                    }
                }
            }
        }
    }

    fun refreshBondedPrinters(hasBluetoothPermission: Boolean) {
        val adapter = bluetoothAdapter
        if (adapter == null) {
            _state.update {
                it.copy(
                    bluetoothAvailable = false,
                    bluetoothEnabled = false,
                    bondedPrinters = emptyList(),
                    connectionSummary = appContext.getString(R.string.printer_bluetooth_not_supported)
                )
            }
            return
        }
        val bluetoothEnabled = adapter.isEnabled
        if (!hasBluetoothPermission) {
            _state.update {
                it.copy(
                    bluetoothAvailable = true,
                    bluetoothEnabled = bluetoothEnabled,
                    bondedPrinters = emptyList()
                )
            }
            return
        }
        val bondedPrinters = readBondedPrinters(adapter)
        _state.update {
            it.copy(
                bluetoothAvailable = true,
                bluetoothEnabled = bluetoothEnabled,
                bondedPrinters = bondedPrinters
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String, hasBluetoothPermission: Boolean) {
        val adapter = bluetoothAdapter
        if (adapter == null) {
            _state.update {
                it.copy(
                    connectionState = PrinterConnectionState.DISCONNECTED,
                    connectionSummary = appContext.getString(R.string.printer_bluetooth_not_supported)
                )
            }
            return
        }
        if (!hasBluetoothPermission) {
            _state.update {
                it.copy(
                    connectionState = PrinterConnectionState.DISCONNECTED,
                    connectionSummary = appContext.getString(R.string.printer_permission_required)
                )
            }
            return
        }
        if (!adapter.isEnabled) {
            _state.update {
                it.copy(
                    bluetoothEnabled = false,
                    connectionState = PrinterConnectionState.DISCONNECTED,
                    connectionSummary = appContext.getString(R.string.printer_bluetooth_disabled)
                )
            }
            return
        }
        val normalizedAddress = address.trim().uppercase(Locale.ROOT)
        if (normalizedAddress.isBlank()) {
            _state.update {
                it.copy(
                    connectionState = PrinterConnectionState.DISCONNECTED,
                    connectionSummary = appContext.getString(R.string.printer_connect_address_required)
                )
            }
            return
        }

        val previousClient = client
        client = null
        previousClient?.disconnect()

        receiveBuffer = ByteArray(0)
        awaitingPoliStatus = false

        val targetPrinter = _state.value.bondedPrinters.firstOrNull { it.address == normalizedAddress }
        val resolvedSpec = resolveModelSpec(
            models = catalogModels,
            printerType = currentPreferences.printerType,
            deviceName = targetPrinter?.name
        )
        activeModelSpec = resolvedSpec

        _state.update {
            it.copy(
                bluetoothAvailable = true,
                bluetoothEnabled = true,
                connectionState = PrinterConnectionState.CONNECTING,
                connectionSummary = appContext.getString(
                    R.string.printer_status_connecting,
                    targetPrinter?.name ?: normalizedAddress
                ),
                connectedAddress = normalizedAddress,
                connectedName = targetPrinter?.name,
                activeModelSpec = resolvedSpec,
                activeDriver = driverTypeForProtocol(resolvedSpec.protocol),
                deviceInfo = null,
                hmT260LStatus = null
            )
        }

        lateinit var createdClient: Q5BluetoothClient
        createdClient = Q5BluetoothClient(
            adapter = adapter,
            onStateChanged = { connectionState, message ->
                scope.launch {
                    if (client !== createdClient) {
                        return@launch
                    }
                    handleConnectionStateChanged(
                        connectionState = connectionState,
                        message = message,
                        address = normalizedAddress,
                        fallbackName = targetPrinter?.name
                    )
                }
            },
            onBytesReceived = { bytes ->
                scope.launch {
                    if (client !== createdClient) {
                        return@launch
                    }
                    handleIncomingBytes(bytes)
                }
            }
        )
        client = createdClient
        createdClient.connect(normalizedAddress)
    }

    fun disconnect() {
        val currentClient = client
        client = null
        currentClient?.disconnect()
        awaitingPoliStatus = false
        receiveBuffer = ByteArray(0)
        _state.update {
            it.copy(
                bluetoothEnabled = bluetoothAdapter?.isEnabled == true,
                connectionState = PrinterConnectionState.DISCONNECTED,
                connectionSummary = appContext.getString(R.string.printer_status_disconnected),
                connectedAddress = null,
                connectedName = null,
                activeDriver = null,
                activeModelSpec = null,
                deviceInfo = null,
                hmT260LStatus = null,
                isPrinting = false
            )
        }
    }

    fun printBitmap(bitmap: Bitmap, onCompleted: (String?) -> Unit) {
        printBitmap(bitmap, currentPreferences.printSettings, onCompleted)
    }

    fun printBitmap(
        bitmap: Bitmap,
        printSettings: PrintSettings,
        onCompleted: (String?) -> Unit,
    ) {
        val currentClient = client
        if (currentClient == null || _state.value.connectionState != PrinterConnectionState.CONNECTED) {
            onCompleted(appContext.getString(R.string.printer_not_connected))
            return
        }
        if (_state.value.isPrinting) {
            onCompleted(appContext.getString(R.string.printer_print_in_progress))
            return
        }
        val spec = _state.value.activeModelSpec ?: activeModelSpec
        val normalizedSettings = printSettings.normalized()
        _state.update { it.copy(isPrinting = true) }
        scope.launch(Dispatchers.IO) {
            val result = runCatching {
                awaitingPoliStatus = false
                UniversalLabelImageEncoder.buildBitmapPrintChunks(
                    bitmap = bitmap,
                    spec = spec,
                    settings = normalizedSettings,
                ).forEach { chunk ->
                    if (chunk.bytes.isNotEmpty()) {
                        currentClient.send(chunk.bytes)
                    }
                    if (chunk.delayAfterMs > 0) {
                        Thread.sleep(chunk.delayAfterMs)
                    }
                }
            }
            withContext(Dispatchers.Main) {
                _state.update { it.copy(isPrinting = false) }
                onCompleted(result.exceptionOrNull()?.message)
            }
        }
    }

    fun queryHmT260LStatus(onCompleted: ((String?) -> Unit)? = null) {
        val currentClient = client
        if (currentClient == null || _state.value.connectionState != PrinterConnectionState.CONNECTED) {
            onCompleted?.invoke(appContext.getString(R.string.printer_not_connected))
            return
        }
        val spec = _state.value.activeModelSpec ?: activeModelSpec
        if (spec.protocol != PrinterProtocolType.POLI) {
            onCompleted?.invoke(null)
            return
        }
        if (_state.value.isPrinting) {
            onCompleted?.invoke(appContext.getString(R.string.printer_print_in_progress))
            return
        }
        _state.update { it.copy(isPrinting = true) }
        scope.launch(Dispatchers.IO) {
            val result = runCatching {
                receiveBuffer = ByteArray(0)
                awaitingPoliStatus = true
                currentClient.send(HmT260LProtocol.queryStatus)
            }
            withContext(Dispatchers.Main) {
                _state.update { it.copy(isPrinting = false) }
                onCompleted?.invoke(result.exceptionOrNull()?.message)
            }
        }
    }

    fun applyHmT260LSettings(
        settings: PrintSettings = currentPreferences.printSettings,
        saveToFlash: Boolean = true,
        onCompleted: (String?) -> Unit,
    ) {
        val currentClient = client
        if (currentClient == null || _state.value.connectionState != PrinterConnectionState.CONNECTED) {
            onCompleted(appContext.getString(R.string.printer_not_connected))
            return
        }
        val spec = _state.value.activeModelSpec ?: activeModelSpec
        if (spec.protocol != PrinterProtocolType.POLI) {
            onCompleted(null)
            return
        }
        if (_state.value.isPrinting) {
            onCompleted(appContext.getString(R.string.printer_print_in_progress))
            return
        }
        val normalized = settings.normalized()
        _state.update { it.copy(isPrinting = true) }
        scope.launch(Dispatchers.IO) {
            val result = runCatching {
                awaitingPoliStatus = false
                currentClient.send(HmT260LProtocol.buildSetDensityCommand(normalized.density))
                Thread.sleep(40)
                currentClient.send(HmT260LProtocol.buildSetPaperTypeCommand(normalized.paperType))
                Thread.sleep(40)
                if (saveToFlash) {
                    currentClient.send(HmT260LProtocol.saveParamZone)
                    Thread.sleep(80)
                }
            }
            withContext(Dispatchers.Main) {
                _state.update { it.copy(isPrinting = false) }
                onCompleted(result.exceptionOrNull()?.message)
            }
        }
    }

    fun printHmT260LSelfTest(onCompleted: (String?) -> Unit) {
        val currentClient = client
        if (currentClient == null || _state.value.connectionState != PrinterConnectionState.CONNECTED) {
            onCompleted(appContext.getString(R.string.printer_not_connected))
            return
        }
        val spec = _state.value.activeModelSpec ?: activeModelSpec
        if (spec.protocol != PrinterProtocolType.POLI) {
            onCompleted(null)
            return
        }
        if (_state.value.isPrinting) {
            onCompleted(appContext.getString(R.string.printer_print_in_progress))
            return
        }
        _state.update { it.copy(isPrinting = true) }
        scope.launch(Dispatchers.IO) {
            val result = runCatching {
                awaitingPoliStatus = false
                currentClient.send(HmT260LProtocol.printSelfTest)
                Thread.sleep(150)
            }
            withContext(Dispatchers.Main) {
                _state.update { it.copy(isPrinting = false) }
                onCompleted(result.exceptionOrNull()?.message)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun readBondedPrinters(adapter: BluetoothAdapter): List<BondedPrinter> {
        val models = catalogModels
        return adapter.bondedDevices
            .orEmpty()
            .map { device ->
                BondedPrinter(
                    name = device.name ?: appContext.getString(R.string.printer_unknown_device),
                    address = device.address
                )
            }
            .sortedWith(
                compareBy<BondedPrinter>(
                    { !isRecognizedPrinterName(it.name, models) },
                    { it.name },
                    { it.address }
                )
            )
    }

    private fun handleConnectionStateChanged(
        connectionState: PrinterConnectionState,
        message: String,
        address: String,
        fallbackName: String?
    ) {
        when (connectionState) {
            PrinterConnectionState.CONNECTING -> {
                val targetName = fallbackName ?: _state.value.connectedName ?: address
                _state.update {
                    it.copy(
                        connectionState = connectionState,
                        connectionSummary = appContext.getString(
                            R.string.printer_status_connecting,
                            targetName
                        ),
                        connectedAddress = address,
                        connectedName = targetName
                    )
                }
            }

            PrinterConnectionState.CONNECTED -> {
                val discoveredName = message
                    .takeIf { it.startsWith("connected to ") }
                    ?.removePrefix("connected to ")
                    ?.takeIf { it.isNotBlank() && !it.equals(address, ignoreCase = true) }
                val targetName = fallbackName ?: discoveredName ?: _state.value.connectedName ?: address
                val resolvedSpec = resolveModelSpec(
                    models = catalogModels,
                    printerType = currentPreferences.printerType,
                    deviceName = targetName
                )
                activeModelSpec = resolvedSpec
                _state.update {
                    it.copy(
                        bluetoothEnabled = bluetoothAdapter?.isEnabled == true,
                        connectionState = connectionState,
                        connectionSummary = appContext.getString(
                            R.string.printer_status_connected,
                            targetName
                        ),
                        connectedAddress = address,
                        connectedName = targetName,
                        activeModelSpec = resolvedSpec,
                        activeDriver = driverTypeForProtocol(resolvedSpec.protocol)
                    )
                }
                when (resolvedSpec.protocol) {
                    PrinterProtocolType.DELI_Q5 -> queryQ5DeviceInfo()
                    PrinterProtocolType.POLI -> queryHmT260LStatus()
                    else -> Unit
                }
            }

            PrinterConnectionState.DISCONNECTED -> {
                val summaryRes = if (message.contains("failed", ignoreCase = true)) {
                    R.string.printer_status_connect_failed
                } else {
                    R.string.printer_status_disconnected
                }
                awaitingPoliStatus = false
                receiveBuffer = ByteArray(0)
                _state.update {
                    it.copy(
                        bluetoothEnabled = bluetoothAdapter?.isEnabled == true,
                        connectionState = connectionState,
                        connectionSummary = appContext.getString(summaryRes),
                        connectedAddress = null,
                        connectedName = null,
                        activeDriver = null,
                        activeModelSpec = null,
                        deviceInfo = null,
                        hmT260LStatus = null,
                        isPrinting = false
                    )
                }
            }
        }
    }

    private fun handleIncomingBytes(bytes: ByteArray) {
        when (activeModelSpec.protocol) {
            PrinterProtocolType.DELI_Q5 -> handleQ5IncomingBytes(bytes)
            PrinterProtocolType.POLI -> handlePoliIncomingBytes(bytes)
            else -> Unit
        }
    }

    private fun handleQ5IncomingBytes(bytes: ByteArray) {
        receiveBuffer += bytes
        val (frames, remaining) = Q5Protocol.tryExtractFrames(receiveBuffer)
        receiveBuffer = remaining
        frames.forEach { frame ->
            if (Q5Protocol.isAck(frame)) {
                return@forEach
            }
            when (frame.command) {
                0x35 -> {
                    val deviceInfo = Q5Protocol.parseDeviceInfo(frame) ?: return@forEach
                    _state.update {
                        it.copy(
                            connectedName = deviceInfo.name,
                            deviceInfo = deviceInfo,
                            connectionSummary = appContext.getString(
                                R.string.printer_status_connected,
                                deviceInfo.name
                            )
                        )
                    }
                }
            }
        }
    }

    private fun handlePoliIncomingBytes(bytes: ByteArray) {
        if (!awaitingPoliStatus) {
            return
        }
        receiveBuffer += bytes
        if (receiveBuffer.size < HmT260LProtocol.STATUS_FRAME_LENGTH) {
            return
        }
        val status = HmT260LProtocol.parseStatusFrame(receiveBuffer)
        if (status != null) {
            awaitingPoliStatus = false
            receiveBuffer = ByteArray(0)
            _state.update { it.copy(hmT260LStatus = status) }
        } else if (receiveBuffer.size > 64) {
            awaitingPoliStatus = false
            receiveBuffer = ByteArray(0)
        }
    }

    private fun queryQ5DeviceInfo() {
        scope.launch(Dispatchers.IO) {
            runCatching {
                client?.send(Q5Protocol.queryDeviceInfo)
            }
        }
    }

    companion object {
        fun isDeliQ5Name(deviceName: String?): Boolean {
            if (deviceName.isNullOrBlank()) return false
            return deviceName.contains("Q5", ignoreCase = true) ||
                deviceName.contains("DELI", ignoreCase = true) ||
                deviceName.contains("得力", ignoreCase = true)
        }

        fun isRecognizedPrinterName(
            deviceName: String?,
            models: List<PrinterModelSpec> = PrinterCatalog.FALLBACK_MODELS,
        ): Boolean {
            if (deviceName.isNullOrBlank()) return false
            if (isDeliQ5Name(deviceName) || HmT260LProtocol.matchesDeviceName(deviceName)) {
                return true
            }
            return models.any { !it.brand.startsWith("通用") && it.matchScoreForBluetoothName(deviceName) > 0 }
        }

        fun resolveModelSpec(
            models: List<PrinterModelSpec>,
            printerType: String,
            deviceName: String?,
        ): PrinterModelSpec {
            if (printerType != UserPreferencesRepository.PRINTER_TYPE_AUTO) {
                PrinterCatalog.findById(models, printerType)?.let { return it }
            }
            return PrinterCatalog.autoDetect(models, deviceName)
        }

        fun resolveDriverType(printerType: String, deviceName: String?): PrinterDriverType {
            val spec = resolveModelSpec(PrinterCatalog.FALLBACK_MODELS, printerType, deviceName)
            return driverTypeForProtocol(spec.protocol)
        }

        private fun driverTypeForProtocol(protocol: PrinterProtocolType): PrinterDriverType {
            return when (protocol) {
                PrinterProtocolType.DELI_Q5 -> PrinterDriverType.DELI_Q5
                else -> PrinterDriverType.HPRT_HM_T260L
            }
        }
    }
}
