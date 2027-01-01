package com.example.lcsc_android_erp.feature.printer

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.lcsc_android_erp.LcscApplication
import com.example.lcsc_android_erp.R
import com.example.lcsc_android_erp.core.datastore.UserPreferences
import com.example.lcsc_android_erp.core.datastore.UserPreferencesRepository
import com.example.lcsc_android_erp.core.printer.BondedPrinter
import com.example.lcsc_android_erp.core.printer.PrintAlignment
import com.example.lcsc_android_erp.core.printer.PrintDensityLevel
import com.example.lcsc_android_erp.core.printer.PrintPaperType
import com.example.lcsc_android_erp.core.printer.PrintSettings
import com.example.lcsc_android_erp.core.printer.PrinterCatalog
import com.example.lcsc_android_erp.core.printer.PrinterConnectionState
import com.example.lcsc_android_erp.core.printer.PrinterModelSpec
import com.example.lcsc_android_erp.core.printer.PrinterProtocolType
import com.example.lcsc_android_erp.core.printer.PrinterTestLabelBuilder
import com.example.lcsc_android_erp.core.printer.Q5PrinterManager
import com.example.lcsc_android_erp.core.printer.formatStatusSummary
import com.example.lcsc_android_erp.core.printer.labelResId
import kotlinx.coroutines.launch

@Composable
fun PrinterRoute(
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val appContainer = (LocalContext.current.applicationContext as LcscApplication).appContainer
    val preferences by appContainer.userPreferencesRepository.preferences.collectAsStateWithLifecycle(
        initialValue = UserPreferences()
    )
    val coroutineScope = rememberCoroutineScope()
    PrinterScreen(
        printerManager = appContainer.q5PrinterManager,
        printerType = preferences.printerType,
        printSettings = preferences.printSettings,
        onPrinterTypeChange = { printerType ->
            coroutineScope.launch {
                appContainer.userPreferencesRepository.setPrinterType(printerType)
            }
        },
        onPrintSettingsChange = { printSettings ->
            coroutineScope.launch {
                appContainer.userPreferencesRepository.updatePrintSettings(printSettings)
            }
        },
        onBack = onBack,
        modifier = modifier
    )
}

@Composable
fun PrinterScreen(
    printerManager: Q5PrinterManager,
    printerType: String,
    printSettings: PrintSettings,
    onPrinterTypeChange: (String) -> Unit,
    onPrintSettingsChange: (PrintSettings) -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by printerManager.state.collectAsStateWithLifecycle()
    val catalogModels = remember(printerManager) { printerManager.catalogModels }
    var hasBluetoothPermission by rememberSaveable {
        mutableStateOf(hasBluetoothPermission(context))
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasBluetoothPermission = hasBluetoothPermission(context)
        printerManager.refreshBondedPrinters(hasBluetoothPermission)
    }
    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        printerManager.refreshBondedPrinters(hasBluetoothPermission)
    }

    LaunchedEffect(hasBluetoothPermission) {
        printerManager.refreshBondedPrinters(hasBluetoothPermission)
    }

    DisposableEffect(lifecycleOwner, printerManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasBluetoothPermission = hasBluetoothPermission(context)
                printerManager.refreshBondedPrinters(hasBluetoothPermission)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val selectedSpec = remember(catalogModels, printerType) {
        if (printerType == UserPreferencesRepository.PRINTER_TYPE_AUTO) {
            null
        } else {
            PrinterCatalog.findById(catalogModels, printerType)
        }
    }

    val visiblePrinters = remember(state.bondedPrinters, selectedSpec) {
        if (selectedSpec == null) {
            state.bondedPrinters
        } else {
            // Sort Bluetooth devices matching the selected model to the top without hiding renamed printers
            state.bondedPrinters.sortedByDescending { printer ->
                selectedSpec.matchScoreForBluetoothName(printer.name)
            }
        }
    }

    val isConnected = state.connectionState == PrinterConnectionState.CONNECTED
    val activeSpec = state.activeModelSpec ?: selectedSpec
    val isConnectedPoli = isConnected && state.activeModelSpec?.protocol == PrinterProtocolType.POLI
    val showLzoToggle = activeSpec == null || activeSpec.protocol == PrinterProtocolType.POLI

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.printer_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        item {
            StatusCard(
                title = stringResource(R.string.printer_connection_title),
                body = when {
                    !state.bluetoothAvailable -> stringResource(R.string.printer_bluetooth_not_supported)
                    !hasBluetoothPermission -> stringResource(R.string.printer_permission_required)
                    !state.bluetoothEnabled -> stringResource(R.string.printer_bluetooth_disabled)
                    else -> state.connectionSummary
                }
            )
        }
        item {
            PrinterModelSelectorCard(
                catalogModels = catalogModels,
                selectedSpec = selectedSpec,
                onSelectAuto = { onPrinterTypeChange(UserPreferencesRepository.PRINTER_TYPE_AUTO) },
                onSelectModel = { spec -> onPrinterTypeChange(spec.id) }
            )
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBluetoothPermission) {
                    Button(
                        onClick = {
                            permissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.BLUETOOTH_CONNECT,
                                    Manifest.permission.BLUETOOTH_SCAN
                                )
                            )
                        }
                    ) {
                        Text(text = stringResource(R.string.printer_request_permission))
                    }
                }
                if (state.bluetoothAvailable && !state.bluetoothEnabled) {
                    Button(
                        onClick = {
                            enableBluetoothLauncher.launch(
                                Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                            )
                        }
                    ) {
                        Text(text = stringResource(R.string.printer_enable_bluetooth))
                    }
                }
                OutlinedButton(
                    onClick = { printerManager.refreshBondedPrinters(hasBluetoothPermission) }
                ) {
                    Text(text = stringResource(R.string.printer_refresh))
                }
                if (isConnected) {
                    OutlinedButton(
                        onClick = printerManager::disconnect
                    ) {
                        Text(text = stringResource(R.string.printer_disconnect))
                    }
                }
            }
        }
        item {
            PrintSettingsCard(
                settings = printSettings,
                activeSpec = activeSpec,
                isConnected = isConnected,
                isConnectedPoli = isConnectedPoli,
                showLzoToggle = showLzoToggle,
                isBusy = state.isPrinting,
                onSettingsChange = onPrintSettingsChange,
                onApplyToPrinter = {
                    printerManager.applyHmT260LSettings(
                        settings = printSettings,
                        saveToFlash = true
                    ) { error ->
                        Toast.makeText(
                            context,
                            error ?: context.getString(R.string.printer_action_apply_settings_success),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onQueryStatus = {
                    printerManager.queryHmT260LStatus { error ->
                        if (error != null) {
                            Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onPrintSelfTest = {
                    printerManager.printHmT260LSelfTest { error ->
                        Toast.makeText(
                            context,
                            error ?: context.getString(R.string.printer_action_self_test_sent),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onPrintTestLabel = {
                    val driverLabel = state.activeModelSpec?.let { "${it.brand} ${it.model}" }
                        ?: context.getString(R.string.printer_type_hprt_hm_t260l)
                    val bitmap = PrinterTestLabelBuilder.createTestBitmap(
                        printerLabel = driverLabel,
                        settings = printSettings,
                        densityLabel = context.getString(printSettings.density.labelResId()),
                        paperTypeLabel = context.getString(printSettings.paperType.labelResId()),
                    )
                    printerManager.printBitmap(bitmap, printSettings) { error ->
                        bitmap.recycle()
                        Toast.makeText(
                            context,
                            error ?: context.getString(R.string.printer_print_success),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
        }
        item {
            Text(
                text = stringResource(R.string.printer_bonded_devices),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }
        if (visiblePrinters.isEmpty()) {
            item {
                StatusCard(
                    body = stringResource(R.string.printer_no_bonded_devices)
                )
            }
        } else {
            items(visiblePrinters, key = { it.address }) { printer ->
                BondedPrinterCard(
                    printer = printer,
                    connectionState = state.connectionState,
                    connectedAddress = state.connectedAddress,
                    hasBluetoothPermission = hasBluetoothPermission,
                    bluetoothEnabled = state.bluetoothEnabled,
                    onConnect = { printerManager.connect(printer.address, hasBluetoothPermission) },
                    onDisconnect = printerManager::disconnect
                )
            }
        }
        if (isConnected && state.activeModelSpec != null && state.deviceInfo == null) {
            val connectedSpec = state.activeModelSpec!!
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.printer_device_info),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            PrinterInfoRow(
                                label = stringResource(R.string.printer_device_name),
                                value = state.connectedName ?: stringResource(R.string.printer_unknown_device)
                            )
                            state.connectedAddress?.let { mac ->
                                PrinterInfoRow(
                                    label = stringResource(R.string.printer_device_mac),
                                    value = mac
                                )
                            }
                            PrinterInfoRow(
                                label = stringResource(R.string.printer_device_model),
                                value = "${connectedSpec.brand} · ${connectedSpec.model}"
                            )
                            PrinterInfoRow(
                                label = stringResource(R.string.printer_device_protocol),
                                value = stringResource(
                                    R.string.printer_model_spec_summary,
                                    connectedSpec.protocol.displayName,
                                    connectedSpec.dpi,
                                    connectedSpec.headWidthMm,
                                    connectedSpec.headWidthDots
                                )
                            )
                            state.hmT260LStatus?.let { status ->
                                PrinterInfoRow(
                                    label = stringResource(R.string.printer_device_status),
                                    value = status.formatStatusSummary(context)
                                )
                                PrinterInfoRow(
                                    label = stringResource(R.string.printer_device_battery),
                                    value = if (status.isCharging) {
                                        stringResource(
                                            R.string.printer_device_battery_charging,
                                            status.batteryPercent
                                        )
                                    } else {
                                        "${status.batteryPercent}%"
                                    }
                                )
                                if (status.temperatureRaw > 0) {
                                    PrinterInfoRow(
                                        label = stringResource(R.string.printer_device_temperature),
                                        value = "${status.temperatureRaw}"
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        state.deviceInfo?.let { info ->
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.printer_device_info),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            PrinterInfoRow(
                                label = stringResource(R.string.printer_device_name),
                                value = info.name
                            )
                            PrinterInfoRow(
                                label = stringResource(R.string.printer_device_mac),
                                value = info.mac
                            )
                            PrinterInfoRow(
                                label = stringResource(R.string.printer_device_protocol),
                                value = stringResource(R.string.printer_protocol_deli_q5)
                            )
                            info.batteryPercent?.let { battery ->
                                PrinterInfoRow(
                                    label = stringResource(R.string.printer_device_battery),
                                    value = "$battery%"
                                )
                            }
                            info.standbyMinutes?.let { standbyMinutes ->
                                PrinterInfoRow(
                                    label = stringResource(R.string.printer_device_standby),
                                    value = stringResource(
                                        R.string.printer_device_standby_minutes,
                                        standbyMinutes
                                    )
                                )
                            }
                            PrinterInfoRow(
                                label = stringResource(R.string.printer_device_firmware),
                                value = info.firmwareVersion
                            )
                            PrinterInfoRow(
                                label = stringResource(R.string.printer_device_serial),
                                value = info.serialNumber
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrinterModelSelectorCard(
    catalogModels: List<PrinterModelSpec>,
    selectedSpec: PrinterModelSpec?,
    onSelectAuto: () -> Unit,
    onSelectModel: (PrinterModelSpec) -> Unit,
) {
    val brands = remember(catalogModels) { PrinterCatalog.orderedBrands(catalogModels) }
    val brandCounts = remember(catalogModels) {
        catalogModels.groupingBy { it.brand }.eachCount()
    }
    val selectedBrand = selectedSpec?.brand
    val brandModels = remember(catalogModels, selectedBrand) {
        if (selectedBrand == null) {
            catalogModels
        } else {
            PrinterCatalog.modelsForBrand(catalogModels, selectedBrand)
        }
    }

    var brandMenuExpanded by remember { mutableStateOf(false) }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    var showModelSearchDialog by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.printer_type_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 【厂家】下拉列表
                    Box(modifier = Modifier.weight(1f)) {
                        DropdownSelectorField(
                            label = stringResource(R.string.printer_brand_label),
                            value = selectedBrand ?: stringResource(R.string.printer_type_auto),
                            onClick = { brandMenuExpanded = true }
                        )
                        DropdownMenu(
                            expanded = brandMenuExpanded,
                            onDismissRequest = { brandMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(text = stringResource(R.string.printer_type_auto)) },
                                onClick = {
                                    brandMenuExpanded = false
                                    onSelectAuto()
                                },
                                trailingIcon = if (selectedSpec == null) {
                                    {
                                        Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = null
                                        )
                                    }
                                } else {
                                    null
                                }
                            )
                            HorizontalDivider()
                            brands.forEach { brand ->
                                val count = brandCounts[brand] ?: 0
                                DropdownMenuItem(
                                    text = { Text(text = "$brand ($count)") },
                                    onClick = {
                                        brandMenuExpanded = false
                                        val firstModel = PrinterCatalog
                                            .modelsForBrand(catalogModels, brand)
                                            .firstOrNull()
                                        if (firstModel != null) {
                                            onSelectModel(firstModel)
                                        }
                                    },
                                    trailingIcon = if (selectedBrand == brand) {
                                        {
                                            Icon(
                                                imageVector = Icons.Outlined.Check,
                                                contentDescription = null
                                            )
                                        }
                                    } else {
                                        null
                                    }
                                )
                            }
                        }
                    }

                    // 【型号】下拉列表（少量机型直接下拉，超过 10 款时弹出可搜索型号列表）
                    Box(modifier = Modifier.weight(1f)) {
                        DropdownSelectorField(
                            label = stringResource(R.string.printer_model_label),
                            value = selectedSpec?.model ?: stringResource(R.string.printer_model_auto_value),
                            onClick = {
                                if (selectedBrand != null && brandModels.size <= 10) {
                                    modelMenuExpanded = true
                                } else {
                                    showModelSearchDialog = true
                                }
                            }
                        )
                        DropdownMenu(
                            expanded = modelMenuExpanded,
                            onDismissRequest = { modelMenuExpanded = false }
                        ) {
                            brandModels.forEach { spec ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(text = spec.model)
                                            Text(
                                                text = "${spec.protocol.displayName} · ${spec.dpi} DPI · ${spec.headWidthMm} mm",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    onClick = {
                                        modelMenuExpanded = false
                                        onSelectModel(spec)
                                    },
                                    trailingIcon = if (selectedSpec?.id == spec.id) {
                                        {
                                            Icon(
                                                imageVector = Icons.Outlined.Check,
                                                contentDescription = null
                                            )
                                        }
                                    } else {
                                        null
                                    }
                                )
                            }
                        }
                    }
                }

                Text(
                    text = if (selectedSpec == null) {
                        stringResource(R.string.printer_model_auto_summary, catalogModels.size)
                    } else {
                        stringResource(
                            R.string.printer_model_spec_summary,
                            selectedSpec.protocol.displayName,
                            selectedSpec.dpi,
                            selectedSpec.headWidthMm,
                            selectedSpec.headWidthDots
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showModelSearchDialog) {
        PrinterModelSearchDialog(
            title = selectedBrand?.let { "$it · ${stringResource(R.string.printer_model_search_title)}" }
                ?: stringResource(R.string.printer_model_search_title),
            models = brandModels,
            selectedModelId = selectedSpec?.id,
            showBrandInSubtitle = selectedBrand == null,
            onDismiss = { showModelSearchDialog = false },
            onSelect = { spec ->
                showModelSearchDialog = false
                onSelectModel(spec)
            }
        )
    }
}

@Composable
private fun DropdownSelectorField(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            enabled = false,
            singleLine = true,
            label = {
                Text(
                    text = label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            trailingIcon = {
                Icon(
                    imageVector = Icons.Outlined.ArrowDropDown,
                    contentDescription = null
                )
            },
            colors = OutlinedTextFieldDefaults.colors(
                disabledTextColor = MaterialTheme.colorScheme.onSurface,
                disabledBorderColor = MaterialTheme.colorScheme.outline,
                disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable(onClick = onClick)
        )
    }
}

@Composable
private fun PrinterModelSearchDialog(
    title: String,
    models: List<PrinterModelSpec>,
    selectedModelId: String?,
    showBrandInSubtitle: Boolean,
    onDismiss: () -> Unit,
    onSelect: (PrinterModelSpec) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(models, query) {
        val q = query.trim()
        if (q.isEmpty()) {
            models
        } else {
            models.filter { spec ->
                spec.model.contains(q, ignoreCase = true) ||
                    spec.brand.contains(q, ignoreCase = true) ||
                    spec.btName.contains(q, ignoreCase = true) ||
                    spec.protocol.displayName.contains(q, ignoreCase = true) ||
                    spec.dpi.toString().contains(q)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = {
                        Text(
                            text = stringResource(R.string.printer_model_search_placeholder),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (filtered.isEmpty()) {
                    Text(
                        text = stringResource(R.string.printer_model_search_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                    ) {
                        items(filtered, key = { it.id }) { spec ->
                            val isSelected = spec.id == selectedModelId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(spec) }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = spec.model,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    val meta = buildString {
                                        if (showBrandInSubtitle) {
                                            append(spec.brand)
                                            append(" · ")
                                        }
                                        append(spec.protocol.displayName)
                                        append(" · ")
                                        append("${spec.dpi} DPI · ${spec.headWidthMm} mm")
                                        if (spec.btName.isNotBlank() &&
                                            !spec.btName.equals(spec.model, ignoreCase = true)
                                        ) {
                                            append(" · BT: ${spec.btName}")
                                        }
                                    }
                                    Text(
                                        text = meta,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.common_close))
            }
        }
    )
}

@Composable
private fun PrintSettingsCard(
    settings: PrintSettings,
    activeSpec: PrinterModelSpec?,
    isConnected: Boolean,
    isConnectedPoli: Boolean,
    showLzoToggle: Boolean,
    isBusy: Boolean,
    onSettingsChange: (PrintSettings) -> Unit,
    onApplyToPrinter: () -> Unit,
    onQueryStatus: () -> Unit,
    onPrintSelfTest: () -> Unit,
    onPrintTestLabel: () -> Unit,
) {
    var widthInput by remember(settings.labelWidthMm) {
        mutableStateOf(settings.labelWidthMm.toString())
    }
    var heightInput by remember(settings.labelHeightMm) {
        mutableStateOf(settings.labelHeightMm.toString())
    }
    val maxWidthMm = activeSpec?.maxPaperWidthMm ?: PrintSettings.MAX_LABEL_WIDTH_MM

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.printer_settings_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Label size presets + custom mm inputs
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.printer_settings_label_size),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrintSettings.PRESET_LABEL_SIZES
                            .filter { it.widthMm <= maxWidthMm + 2 }
                            .forEach { preset ->
                                val selected = settings.labelWidthMm == preset.widthMm &&
                                    settings.labelHeightMm == preset.heightMm
                                PrinterOptionButton(
                                    text = "${preset.widthMm}×${preset.heightMm}",
                                    selected = selected,
                                    onClick = {
                                        widthInput = preset.widthMm.toString()
                                        heightInput = preset.heightMm.toString()
                                        onSettingsChange(
                                            settings.copy(
                                                labelWidthMm = preset.widthMm,
                                                labelHeightMm = preset.heightMm
                                            )
                                        )
                                    }
                                )
                            }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = widthInput,
                            onValueChange = { raw ->
                                val digits = raw.filter(Char::isDigit).take(3)
                                widthInput = digits
                                digits.toIntOrNull()?.let { parsed ->
                                    if (parsed in PrintSettings.MIN_LABEL_WIDTH_MM..PrintSettings.MAX_LABEL_WIDTH_MM) {
                                        onSettingsChange(settings.copy(labelWidthMm = parsed))
                                    }
                                }
                            },
                            label = { Text(text = stringResource(R.string.printer_settings_width_mm)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = heightInput,
                            onValueChange = { raw ->
                                val digits = raw.filter(Char::isDigit).take(3)
                                heightInput = digits
                                digits.toIntOrNull()?.let { parsed ->
                                    if (parsed in PrintSettings.MIN_LABEL_HEIGHT_MM..PrintSettings.MAX_LABEL_HEIGHT_MM) {
                                        onSettingsChange(settings.copy(labelHeightMm = parsed))
                                    }
                                }
                            },
                            label = { Text(text = stringResource(R.string.printer_settings_height_mm)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        text = if (activeSpec != null) {
                            stringResource(
                                R.string.printer_settings_size_hint_dynamic,
                                activeSpec.maxPaperWidthMm,
                                activeSpec.dpi,
                                activeSpec.headWidthMm,
                                activeSpec.headWidthDots
                            )
                        } else {
                            stringResource(R.string.printer_settings_size_hint)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Print density selector
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.printer_settings_density),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrintDensityLevel.entries.forEach { level ->
                            PrinterOptionButton(
                                text = stringResource(level.labelResId()),
                                selected = settings.density == level,
                                onClick = {
                                    onSettingsChange(settings.copy(density = level))
                                }
                            )
                        }
                    }
                }

                // Paper type selector
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.printer_settings_paper_type),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            PrintPaperType.LABEL,
                            PrintPaperType.BLACK_MARK,
                            PrintPaperType.CONTINUOUS
                        ).forEach { paperType ->
                            PrinterOptionButton(
                                text = stringResource(paperType.labelResId()),
                                selected = settings.paperType == paperType,
                                onClick = {
                                    onSettingsChange(settings.copy(paperType = paperType))
                                }
                            )
                        }
                    }
                }

                // Alignment selector
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.printer_settings_alignment),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrintAlignment.entries.forEach { alignment ->
                            PrinterOptionButton(
                                text = stringResource(alignment.labelResId()),
                                selected = settings.alignment == alignment,
                                onClick = {
                                    onSettingsChange(settings.copy(alignment = alignment))
                                }
                            )
                        }
                    }
                }

                // Print copies stepper
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.printer_settings_copies),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                onSettingsChange(
                                    settings.copy(
                                        copies = (settings.copies - 1).coerceAtLeast(PrintSettings.MIN_COPIES)
                                    )
                                )
                            },
                            enabled = settings.copies > PrintSettings.MIN_COPIES
                        ) {
                            Text(text = "-")
                        }
                        Text(
                            text = settings.copies.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        OutlinedButton(
                            onClick = {
                                onSettingsChange(
                                    settings.copy(
                                        copies = (settings.copies + 1).coerceAtMost(PrintSettings.MAX_COPIES)
                                    )
                                )
                            },
                            enabled = settings.copies < PrintSettings.MAX_COPIES
                        ) {
                            Text(text = "+")
                        }
                    }
                }

                // LZO compression toggle (PoLi printers)
                if (showLzoToggle) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.printer_settings_lzo_compression),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.printer_settings_lzo_compression_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.useLzoCompression,
                            onCheckedChange = { enabled ->
                                onSettingsChange(settings.copy(useLzoCompression = enabled))
                            }
                        )
                    }
                }

                // Hardware actions when connected
                if (isConnected) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (isConnectedPoli) {
                            Button(
                                onClick = onApplyToPrinter,
                                enabled = !isBusy
                            ) {
                                Text(text = stringResource(R.string.printer_action_apply_settings))
                            }
                            OutlinedButton(
                                onClick = onQueryStatus,
                                enabled = !isBusy
                            ) {
                                Text(text = stringResource(R.string.printer_action_query_status))
                            }
                            OutlinedButton(
                                onClick = onPrintSelfTest,
                                enabled = !isBusy
                            ) {
                                Text(text = stringResource(R.string.printer_action_self_test))
                            }
                        }
                        OutlinedButton(
                            onClick = onPrintTestLabel,
                            enabled = !isBusy
                        ) {
                            Text(text = stringResource(R.string.printer_action_print_test_label))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrinterOptionButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    if (selected) {
        Button(onClick = onClick) {
            Text(text = text)
        }
    } else {
        OutlinedButton(onClick = onClick) {
            Text(text = text)
        }
    }
}

@Composable
private fun BondedPrinterCard(
    printer: BondedPrinter,
    connectionState: PrinterConnectionState,
    connectedAddress: String?,
    hasBluetoothPermission: Boolean,
    bluetoothEnabled: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    val isCurrentPrinter = connectedAddress == printer.address
    val isConnected = isCurrentPrinter && connectionState == PrinterConnectionState.CONNECTED
    val isConnecting = isCurrentPrinter && connectionState == PrinterConnectionState.CONNECTING

    Card {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = printer.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = printer.address,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            when {
                isConnecting -> {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .width(20.dp)
                            .height(20.dp),
                        strokeWidth = 2.dp
                    )
                }

                isConnected -> {
                    OutlinedButton(onClick = onDisconnect) {
                        Text(text = stringResource(R.string.printer_disconnect))
                    }
                }

                else -> {
                    Button(
                        onClick = onConnect,
                        enabled = hasBluetoothPermission && bluetoothEnabled
                    ) {
                        Text(text = stringResource(R.string.printer_connect))
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusCard(
    body: String,
    modifier: Modifier = Modifier,
    title: String? = null
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            title?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PrinterInfoRow(
    label: String,
    value: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}

private fun hasBluetoothPermission(context: android.content.Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return true
    }
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.BLUETOOTH_CONNECT
    ) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_SCAN
        ) == PackageManager.PERMISSION_GRANTED
}
