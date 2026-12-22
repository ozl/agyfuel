package com.example.antigravitylimits.ui.onboarding

import android.Manifest
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.antigravitylimits.data.model.QuotaUtils
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.repository.QuotaRepository
import com.example.antigravitylimits.data.storage.LimitsPreferences
import com.example.antigravitylimits.ui.components.LargeSimulatedWidget
import com.example.antigravitylimits.ui.components.MediumSimulatedWidget
import com.example.antigravitylimits.ui.components.SmallSimulatedWidget
import com.example.antigravitylimits.widget.WidgetPinHelper
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(
    repository: QuotaRepository,
    preferences: LimitsPreferences,
    onComplete: () -> Unit
) {
    val context = LocalContext.current
    val viewModel = androidx.lifecycle.viewmodel.compose.viewModel {
        OnboardingViewModel(repository, preferences)
    }
    val uiState by viewModel.uiState.collectAsState()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        viewModel.setNotificationPermission(isGranted)
    }

    val stepProgress = when (uiState.currentStep) {
        OnboardingStep.PRE_FLIGHT -> 0.25f
        OnboardingStep.CONNECT_PAIR -> 0.50f
        OnboardingStep.WIDGET_PREVIEW -> 0.75f
        OnboardingStep.COMPLETE -> 1.00f
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "AGYFuel Setup",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                        val stepSubtitle = OnboardingLogic.getStepSubtitle(uiState.currentStep)
                        Text(
                            text = stepSubtitle,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (uiState.currentStep != OnboardingStep.COMPLETE) {
                        TextButton(onClick = { viewModel.dismissOnboarding(onComplete) }) {
                            Text("Skip", fontSize = 13.sp)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            LinearProgressIndicator(
                progress = { stepProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            Spacer(modifier = Modifier.height(18.dp))

            when (uiState.currentStep) {
                OnboardingStep.PRE_FLIGHT -> {
                    PreFlightStepContent(
                        uiState = uiState,
                        onRequestNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                viewModel.setNotificationPermission(true)
                            }
                        },
                        onContinue = { viewModel.goToStep(OnboardingStep.CONNECT_PAIR) }
                    )
                }
                OnboardingStep.CONNECT_PAIR -> {
                    ConnectPairStepContent(
                        uiState = uiState,
                        onAddressChange = { viewModel.setCollectorAddress(it) },
                        onCodeChange = { viewModel.setPairingCode(it) },
                        onTestAddress = { viewModel.testCollectorAddress() },
                        onScanQr = { viewModel.handleScannedQr(it) },
                        onScanFailure = { viewModel.handleScanFailure(it) },
                        onPair = { viewModel.pairWithCollector() },
                        onRefresh = { viewModel.refreshQr() },
                        onNext = { viewModel.goToStep(OnboardingStep.WIDGET_PREVIEW) },
                        onBack = { viewModel.goToStep(OnboardingStep.PRE_FLIGHT) }
                    )
                }
                OnboardingStep.WIDGET_PREVIEW -> {
                    WidgetPreviewStepContent(
                        uiState = uiState,
                        onSelectTab = { viewModel.setSelectedWidgetIndex(it) },
                        onPinWidget = { size ->
                            val ok = viewModel.pinWidget(context, size)
                            val name = when (size) {
                                WidgetPinHelper.WidgetSize.SMALL -> "Small 2×2"
                                WidgetPinHelper.WidgetSize.MEDIUM -> "Medium 4×2"
                                WidgetPinHelper.WidgetSize.LARGE -> "Large 4×4"
                            }
                            if (ok) {
                                Toast.makeText(context, "Pinned $name widget to home screen", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Long-press home screen -> Widgets -> Antigravity Limits", Toast.LENGTH_LONG).show()
                            }
                        },
                        onNext = { viewModel.goToStep(OnboardingStep.COMPLETE) },
                        onBack = { viewModel.goToStep(OnboardingStep.CONNECT_PAIR) }
                    )
                }
                OnboardingStep.COMPLETE -> {
                    CompleteStepContent(
                        uiState = uiState,
                        onRetryLiveSync = { viewModel.testConnection() },
                        onFinish = { viewModel.completeOnboarding(onComplete) }
                    )
                }
            }
        }
    }
}

@Composable
fun StatusBadge(statusText: String) {
    val (bgColor, fgColor) = when (statusText) {
        OnboardingLogic.STATUS_CONNECTED_LIVE -> Color(0xFFC8E6C9) to Color(0xFF1B5E20)
        OnboardingLogic.STATUS_CONNECTING -> Color(0xFFFFF9C4) to Color(0xFFF57F17)
        OnboardingLogic.STATUS_PAIRING_REQUIRED -> Color(0xFFFFE0B2) to Color(0xFFE65100)
        OnboardingLogic.STATUS_COLLECTOR_NOT_FOUND -> Color(0xFFFFCDD2) to Color(0xFFB71C1C)
        OnboardingLogic.STATUS_CACHED -> Color(0xFFBBDEFB) to Color(0xFF0D47A1)
        OnboardingLogic.STATUS_STALE -> Color(0xFFFFE0B2) to Color(0xFFE65100)
        OnboardingLogic.STATUS_UNAVAILABLE -> Color(0xFFE0E0E0) to Color(0xFF424242)
        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(fgColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = statusText,
                color = fgColor,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
fun PreFlightStepContent(
    uiState: OnboardingUiState,
    onRequestNotificationPermission: () -> Unit,
    onContinue: () -> Unit
) {
    Text(
        text = "Welcome to Antigravity Limits",
        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = "Real-time AI model quota monitoring with zero cloud harvesting.",
        style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    )

    Spacer(modifier = Modifier.height(18.dp))

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "System Setup Checks",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
            Spacer(modifier = Modifier.height(12.dp))

            CheckItem(
                icon = Icons.Default.Lan,
                title = "Collector Bridge",
                desc = "Direct link to workstation collector."
            )
            Spacer(modifier = Modifier.height(10.dp))

            CheckItem(
                icon = Icons.Default.Security,
                title = "One-Time Pairing",
                desc = "Short 6-digit cryptographic handshake. Never exposes raw tokens."
            )
            Spacer(modifier = Modifier.height(10.dp))

            CheckItem(
                icon = Icons.Default.ElectricBolt,
                title = "Live Telemetry",
                desc = "Tracks Gemini & Claude rate limits, 5h countdowns, and weekly quotas."
            )
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (uiState.hasNotificationPermission) Icons.Default.NotificationsActive else Icons.Default.Notifications,
                        contentDescription = null,
                        tint = if (uiState.hasNotificationPermission) Color(0xFF2E7D32) else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("Notifications", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(
                            text = if (uiState.hasNotificationPermission) "Enabled for quota alerts" else "Permission required for low-quota alerts",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!uiState.hasNotificationPermission) {
                    OutlinedButton(
                        onClick = onRequestNotificationPermission,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Enable", fontSize = 12.sp)
                    }
                } else {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Granted",
                        tint = Color(0xFF2E7D32),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(24.dp))

    Button(
        onClick = onContinue,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp)
    ) {
        Text("Continue to Pairing", fontWeight = FontWeight.Bold)
    }
}

@Composable
fun CheckItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    desc: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(desc, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun ConnectPairStepContent(
    uiState: OnboardingUiState,
    onAddressChange: (String) -> Unit,
    onCodeChange: (String) -> Unit,
    onTestAddress: () -> Unit,
    onScanQr: (String) -> Unit,
    onScanFailure: (String) -> Unit = {},
    onPair: () -> Unit,
    onRefresh: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var showQrInputDialog by remember { mutableStateOf(false) }
    var qrInputText by remember { mutableStateOf("") }

    var showScanner by remember { mutableStateOf(false) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) showScanner = true
        else onScanFailure("Camera access was declined. Paste pairing details or enter them below.")
    }
    val pastePairingDetails = {
        val text = try {
            context.getSystemService(ClipboardManager::class.java)
                ?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        } catch (_: SecurityException) {
            null
        }
        if (PairingQrParser.parse(text) is PairingQrResult.Valid && text != null) {
            onScanQr(text)
        } else {
            showQrInputDialog = true
        }
    }

    if (showQrInputDialog) {
        AlertDialog(
            onDismissRequest = {
                showQrInputDialog = false
                qrInputText = ""
            },
            title = { Text("Paste pairing details", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Column {
                    Text(
                        "No valid pairing details were found on the clipboard. Paste the details copied from your workstation, or enter the address and code below.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = qrInputText,
                        onValueChange = { qrInputText = it },
                        label = { Text("QR Payload JSON") },
                        placeholder = { Text("{\"endpoint\":\"...\",\"code\":\"123456\",\"exp\":...}") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 4
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val input = qrInputText
                        showQrInputDialog = false
                        qrInputText = ""
                        onScanQr(input)
                    },
                    enabled = qrInputText.isNotBlank()
                ) {
                    Text("Apply")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showQrInputDialog = false
                        qrInputText = ""
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Connect to Workstation",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
        )
        StatusBadge(uiState.connectionStatus)
    }

    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = "Pair with your workstation running the Limits Collector.",
        style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    )

    Spacer(modifier = Modifier.height(16.dp))

    Text(
        "Paste pairing details from your workstation, or enter the address and code below.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(8.dp))
    OutlinedButton(
        onClick = pastePairingDetails,
        enabled = !uiState.isPairing,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text("Paste pairing details")
    }
    TextButton(
        onClick = {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                showScanner = true
            } else {
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
        },
        enabled = !uiState.isPairing && !showScanner
    ) {
        Icon(Icons.Default.QrCodeScanner, contentDescription = null)
        Spacer(modifier = Modifier.width(6.dp))
        Text("Scan QR (optional)")
    }
    if (uiState.collectorAddress.isNotBlank()) {
        TextButton(onClick = onRefresh, enabled = !uiState.isFetchingQr && !uiState.isPairing) {
            Text(if (uiState.isFetchingQr) "Loading pairing details…" else "Load from saved workstation")
        }
    }
    if (showScanner) {
        OptionalPairingScanner(
            onScan = { payload ->
                showScanner = false
                onScanQr(payload)
            },
            onFailure = { message ->
                showScanner = false
                onScanFailure(message)
            },
            onClose = { showScanner = false }
        )
    }

    // Test Link Card
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("Workstation Address Link", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Checks reachability of the configured collector address.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onTestAddress,
                enabled = !uiState.isDiscovering,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp)
            ) {
                if (uiState.isDiscovering) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Testing collector connection…", fontSize = 12.sp)
                } else {
                    Icon(imageVector = Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Test Collector Address", fontSize = 12.sp)
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(16.dp))

    // Manual Entry Form
    OutlinedTextField(
        value = uiState.collectorAddress,
        onValueChange = onAddressChange,
        label = { Text("Collector Address") },
        placeholder = { Text("https://your-domain.example/quota") },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        singleLine = true,
        enabled = !uiState.isPairing
    )

    Spacer(modifier = Modifier.height(12.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = uiState.pairingCode,
            onValueChange = onCodeChange,
            label = { Text("6-Digit Code") },
            placeholder = { Text("123456") },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            enabled = !uiState.isPairing
        )

        Button(
            onClick = onPair,
            enabled = !uiState.isPairing &&
                OnboardingLogic.isValidCollectorAddress(uiState.collectorAddress.trim()) &&
                OnboardingLogic.isValidPairingCode(uiState.pairingCode.trim()),
            modifier = Modifier.height(56.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            if (uiState.isPairing) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
            } else {
                Text("Pair", fontWeight = FontWeight.Bold)
            }
        }
    }

    if (uiState.infoMessage != null) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = uiState.infoMessage,
            color = MaterialTheme.colorScheme.primary,
            fontSize = 11.sp
        )
    }

    if (uiState.errorMessage != null) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = uiState.errorMessage,
            color = MaterialTheme.colorScheme.error,
            fontSize = 11.sp
        )
    }

    Spacer(modifier = Modifier.height(12.dp))

    Text(
        text = "On your workstation, choose Connect a phone in the collector controls. Enter the address and 6-digit code, or paste the pairing details.",
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Spacer(modifier = Modifier.height(24.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Back")
        }

        Button(
            onClick = onNext,
            enabled = uiState.isPaired,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Next: Widgets", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun OptionalPairingScanner(
    onScan: (String) -> Unit,
    onFailure: (String) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember(context) { PreviewView(context) }
    val currentOnScan by rememberUpdatedState(onScan)
    val currentOnFailure by rememberUpdatedState(onFailure)

    DisposableEffect(lifecycleOwner, previewView) {
        val executor = ContextCompat.getMainExecutor(context)
        val scanner = BarcodeScanning.getClient()
        val preview = androidx.camera.core.Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        var active = true
        var delivered = false
        var provider: ProcessCameraProvider? = null
        val cameraError = "The camera could not scan. Paste pairing details or enter them below."
        analysis.setAnalyzer(executor) { imageProxy: ImageProxy ->
            val mediaImage = imageProxy.image
            if (!active || mediaImage == null) {
                imageProxy.close()
            } else {
                val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                scanner.process(image)
                    .addOnSuccessListener(executor) { barcodes ->
                        val payload = barcodes.firstNotNullOfOrNull { it.rawValue }
                        if (active && !delivered && payload != null) {
                            delivered = true
                            currentOnScan(payload)
                        }
                    }
                    .addOnFailureListener(executor) {
                        if (active && !delivered) {
                            delivered = true
                            currentOnFailure(cameraError)
                        }
                    }
                    .addOnCompleteListener(executor) { imageProxy.close() }
            }
        }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (active) {
                try {
                    provider = future.get()
                    provider?.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                } catch (_: Exception) {
                    if (!delivered) {
                        delivered = true
                        currentOnFailure(cameraError)
                    }
                }
            }
        }, executor)
        onDispose {
            active = false
            analysis.clearAnalyzer()
            provider?.unbind(preview, analysis)
            scanner.close()
        }
    }
    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxWidth().height(200.dp))
    TextButton(onClick = onClose) { Text("Close camera") }
}

@Composable
fun WidgetPreviewStepContent(
    uiState: OnboardingUiState,
    onSelectTab: (Int) -> Unit,
    onPinWidget: (WidgetPinHelper.WidgetSize) -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Select & Pin Widget",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
        )
        StatusBadge(uiState.connectionStatus)
    }

    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = "Choose your preferred layout and pin it to your Pixel home screen.",
        style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    )

    Spacer(modifier = Modifier.height(14.dp))

    val clampedIndex = OnboardingLogic.coerceWidgetIndex(uiState.selectedWidgetIndex)

    // Widget Size Switcher TabRow
    TabRow(
        selectedTabIndex = clampedIndex,
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp)),
        divider = {}
    ) {
        listOf("Small 2×2", "Medium 4×2", "Large 4×4").forEachIndexed { index, label ->
            val isSelected = clampedIndex == index
            Tab(
                selected = isSelected,
                onClick = { onSelectTab(index) },
                text = {
                    Text(
                        text = label,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 12.sp
                    )
                }
            )
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    val previewState = uiState.limitsState ?: QuotaUtils.createInitialState()

    // Simulated Widget Frame
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        when (clampedIndex) {
            0 -> SmallSimulatedWidget(previewState)
            1 -> MediumSimulatedWidget(previewState)
            else -> LargeSimulatedWidget(previewState)
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    val currentTargetSize = when (clampedIndex) {
        0 -> WidgetPinHelper.WidgetSize.SMALL
        1 -> WidgetPinHelper.WidgetSize.MEDIUM
        else -> WidgetPinHelper.WidgetSize.LARGE
    }
    val currentSizeLabel = listOf("Small 2×2", "Medium 4×2", "Large 4×4")[clampedIndex]

    Button(
        onClick = { onPinWidget(currentTargetSize) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
    ) {
        Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text("Add $currentSizeLabel to Home Screen", fontWeight = FontWeight.Bold)
    }

    Spacer(modifier = Modifier.height(8.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedButton(
            onClick = {
                onSelectTab(0)
                onPinWidget(WidgetPinHelper.WidgetSize.SMALL)
            },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(10.dp)
        ) {
            Text("+ Small", fontSize = 11.sp)
        }
        OutlinedButton(
            onClick = {
                onSelectTab(1)
                onPinWidget(WidgetPinHelper.WidgetSize.MEDIUM)
            },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(10.dp)
        ) {
            Text("+ Medium", fontSize = 11.sp)
        }
        OutlinedButton(
            onClick = {
                onSelectTab(2)
                onPinWidget(WidgetPinHelper.WidgetSize.LARGE)
            },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(10.dp)
        ) {
            Text("+ Large", fontSize = 11.sp)
        }
    }

    Spacer(modifier = Modifier.height(24.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Back")
        }

        Button(
            onClick = onNext,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Next: Confirm", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun CompleteStepContent(
    uiState: OnboardingUiState,
    onRetryLiveSync: () -> Unit,
    onFinish: () -> Unit
) {
    val isEligible = OnboardingLogic.isEligibleForCompletion(
        isPaired = uiState.isPaired,
        sourceStatus = uiState.limitsState?.sourceStatus,
        currentStep = uiState.currentStep
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isEligible) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = if (isEligible) Icons.Default.CheckCircle else Icons.Default.HourglassEmpty,
                contentDescription = null,
                tint = if (isEligible) Color(0xFF2E7D32) else Color(0xFFE65100),
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = if (isEligible) "Setup Complete" else "Live Telemetry Required",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (isEligible) {
                    "Your device is paired and telemetry is live."
                } else {
                    "Setup requires active live telemetry before finishing. Current status: ${uiState.connectionStatus}."
                },
                style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
            )
            Spacer(modifier = Modifier.height(14.dp))
            StatusBadge(uiState.connectionStatus)

            if (!isEligible) {
                Spacer(modifier = Modifier.height(14.dp))
                OutlinedButton(
                    onClick = onRetryLiveSync,
                    enabled = !uiState.isTesting,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    if (uiState.isTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Syncing…", fontSize = 12.sp)
                    } else {
                        Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Retry Live Sync", fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (uiState.errorMessage != null) {
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = uiState.errorMessage,
            color = MaterialTheme.colorScheme.error,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }

    Spacer(modifier = Modifier.height(16.dp))

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("Widget Quick Interactions", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(6.dp))
            Text("• Tap header or footer to open Settings & Sync Info.", fontSize = 11.sp)
            Text("• Tap body or quota rings to toggle Bars ↔ Circles.", fontSize = 11.sp)
            Text("• Tap SYNC to immediately refresh live quota data.", fontSize = 11.sp)
        }
    }

    Spacer(modifier = Modifier.height(28.dp))

    Button(
        onClick = onFinish,
        enabled = isEligible,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp)
    ) {
        Text("Go to Dashboard", fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}
