package com.coremag.logger.ui

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.coremag.logger.LoggerViewModel
import com.coremag.logger.model.OrientationMode
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

enum class FieldUnit(val label: String, val k: Float, val fmt: String) {
    UT("µT", 1f, "%.2f"), NT("nT", 1000f, "%.0f"), G("G", 0.01f, "%.5f")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveScreen(vm: LoggerViewModel, onBack: () -> Unit, onFinished: (String?) -> Unit) {
    val d = vm.draft ?: run { LaunchedEffect(Unit) { onFinished(null) }; return }
    val ctx = LocalContext.current
    var camOk by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { camOk = it }
    LaunchedEffect(Unit) { if (!camOk) permLauncher.launch(Manifest.permission.CAMERA) }

    DisposableEffect(Unit) { vm.engine.start(); onDispose { vm.engine.stop() } }
    val r by vm.engine.reading.collectAsStateWithLifecycle()

    // poll the optical-flow tracker for the UI
    var pos by remember { mutableDoubleStateOf(0.0) }
    var quality by remember { mutableFloatStateOf(0f) }
    var mvx by remember { mutableFloatStateOf(0f) }
    var mvy by remember { mutableFloatStateOf(0f) }
    var dir by remember { mutableFloatStateOf(Float.NaN) }
    LaunchedEffect(Unit) {
        while (true) {
            pos = vm.analyzer.position; quality = vm.analyzer.quality
            mvx = vm.analyzer.motionX; mvy = vm.analyzer.motionY; dir = vm.analyzer.direction
            delay(80)
        }
    }

    var unit by remember { mutableStateOf(FieldUnit.UT) }
    var torch by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var confirmStop by remember { mutableStateOf(false) }
    var zeroMsg by remember { mutableStateOf<String?>(null) }
    val needZero = d.mode == OrientationMode.GYRO_LOCKED && !vm.engine.headingZeroed

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(d.holeId + if (d.boxId.isNotBlank()) " · ${d.boxId}" else "", style = MaterialTheme.typography.titleMedium)
                        Text(String.format(Locale.US, "%.2f → %.2f m · %s", d.startDepth, d.endDepth, d.mode.label),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !vm.recording) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(onClick = { torch = !torch; camera?.cameraControl?.enableTorch(torch) }) {
                        Icon(if (torch) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff, "Torch")
                    }
                    TextButton(onClick = { unit = FieldUnit.entries[(unit.ordinal + 1) % FieldUnit.entries.size] }) { Text(unit.label) }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (d.mode == OrientationMode.GYRO_LOCKED) {
                        FilledTonalButton(onClick = {
                            zeroMsg = if (vm.engine.zeroHeading()) "North set: phone top edge = 0°" else "Gyro orientation not ready yet"
                        }, enabled = !vm.recording) { Icon(Icons.Filled.Explore, null); Spacer(Modifier.width(6.dp)); Text("Zero north") }
                    }
                    FilledTonalIconButton(onClick = { vm.snapshotNow() }, enabled = vm.recording && camOk) {
                        Icon(Icons.Filled.PhotoCamera, "Photo now")
                    }
                    Spacer(Modifier.weight(1f))
                    if (!vm.recording) {
                        Button(
                            onClick = { vm.startRecording() }, enabled = r.oriented && !needZero,
                            shape = RoundedCornerShape(28.dp), modifier = Modifier.height(56.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Color.White)
                        ) { Icon(Icons.Filled.FiberManualRecord, null); Spacer(Modifier.width(8.dp)); Text("Record") }
                    } else {
                        Button(
                            onClick = { confirmStop = true },
                            shape = RoundedCornerShape(28.dp), modifier = Modifier.height(56.dp)
                        ) { Icon(Icons.Filled.Stop, null); Spacer(Modifier.width(8.dp)); Text("Stop & fit") }
                    }
                }
            }
        }
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ---- camera with live overlay ----
            Box(
                Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(24.dp))
                    .background(Color.Black)
            ) {
                if (camOk) CameraPreview(vm.analyzer, Modifier.fillMaxSize()) { camera = it }
                else Text("Camera permission is needed for movement detection and core photos.",
                    color = Color.White, modifier = Modifier.align(Alignment.Center).padding(24.dp))
                MotionOverlay(mvx, mvy, d.axis.sx, d.axis.sy, Modifier.fillMaxSize())
                // value pill
                Column(
                    Modifier.align(Alignment.TopStart).padding(12.dp).clip(RoundedCornerShape(16.dp))
                        .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text("TOTAL F", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                    Text(String.format(Locale.US, unit.fmt, r.f * unit.k) + " " + unit.label,
                        color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, fontFamily = Mono)
                }
                Column(
                    Modifier.align(Alignment.TopEnd).padding(12.dp).clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.55f)).padding(8.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(String.format(Locale.US, "%+.3f fr", pos), color = Color.White, fontFamily = Mono, style = MaterialTheme.typography.labelLarge)
                    Text(if (dir.isNaN()) "still" else String.format(Locale.US, "move %03.0f°", dir),
                        color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
                    LinearProgressIndicator(progress = { quality }, modifier = Modifier.width(64.dp).padding(top = 4.dp),
                        color = if (quality > 0.55f) Ok else Amber, trackColor = Color.White.copy(alpha = 0.2f))
                }
                if (vm.liveF.size > 1) {
                    Sparkline(vm.liveF, Amber, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(80.dp)
                        .background(Color.Black.copy(alpha = 0.35f)))
                }
                if (vm.recording) {
                    Row(
                        Modifier.align(Alignment.BottomStart).padding(10.dp).padding(bottom = 80.dp)
                            .clip(RoundedCornerShape(50)).background(Danger).padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(String.format(Locale.US, "● REC %02d:%02d · %d pts · %d img",
                            vm.elapsed.toInt() / 60, vm.elapsed.toInt() % 60, vm.sampleCount, vm.snapshotCount),
                            color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            zeroMsg?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            if (needZero) InfoBanner("Point the phone's top edge to north (or your core reference line), hold it level, then tap Zero north.")
            if (r.accuracy < 2 && r.f > 0) InfoBanner("Magnetometer needs calibration: wave the phone in a figure-8 away from the core, then come back.")

            // ---- corrected components ----
            ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Level, north-up field", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ValueTile("X north", r.x, unit, Color(0xFF4F9DFF), Modifier.weight(1f))
                        ValueTile("Y east", r.y, unit, Color(0xFF3CCB7F), Modifier.weight(1f))
                        ValueTile("Z down", r.z, unit, Color(0xFFB57BFF), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ValueTile("H", r.h, unit, Teal, Modifier.weight(1f))
                        AngleTile("Incl.", r.inc, Modifier.weight(1f))
                        AngleTile("Decl.", r.dec, Modifier.weight(1f))
                    }
                    Text(String.format(Locale.US, "Raw device axes: %.2f, %.2f, %.2f µT", r.mx, r.my, r.mz),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = Mono)
                }
            }

            // ---- tilt + heading ----
            ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    BubbleLevel(r.pitch, r.roll, Modifier.size(96.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val tilt = hypot(r.pitch, r.roll)
                        Text(if (tilt < 2f) "Level" else String.format(Locale.US, "Tilted %.1f° · corrected", tilt),
                            style = MaterialTheme.typography.titleSmall, color = if (tilt < 2f) Ok else Amber)
                        Text(String.format(Locale.US, "Pitch %+.1f°   Roll %+.1f°", r.pitch, r.roll), fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
                        Text(String.format(Locale.US, "Heading %05.1f° %s", r.azimuth, if (d.declination != 0.0) "true" else "mag."),
                            fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
                        Text(accuracyText(r.accuracy), style = MaterialTheme.typography.bodySmall,
                            color = if (r.accuracy >= 2) Ok else Amber)
                    }
                    CompassDial(r.azimuth, Modifier.size(88.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Stop and fit to meterage?") },
            text = {
                Text(String.format(Locale.US, "%d samples and %d photos will be placed between %.2f m and %.2f m.",
                    vm.sampleCount, vm.snapshotCount, d.startDepth, d.endDepth))
            },
            confirmButton = { TextButton(onClick = { confirmStop = false; onFinished(vm.stopRecording()) }) { Text("Stop & save") } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Keep logging") } }
        )
    }
}

private fun accuracyText(a: Int) = when (a) {
    3 -> "Magnetometer accuracy: high"; 2 -> "Magnetometer accuracy: medium"
    1 -> "Magnetometer accuracy: low"; else -> "Magnetometer unreliable"
}

@Composable
private fun InfoBanner(text: String) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Info, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

@Composable
private fun ValueTile(label: String, v: Float, unit: FieldUnit, color: Color, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = 0.12f)).padding(10.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
        Text(String.format(Locale.US, unit.fmt, v * unit.k), style = MaterialTheme.typography.titleMedium, fontFamily = Mono, maxLines = 1)
        Text(unit.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AngleTile(label: String, v: Float, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(String.format(Locale.US, "%+.1f", v), style = MaterialTheme.typography.titleMedium, fontFamily = Mono)
        Text("deg", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Crosshair, core-axis guide and an arrow for the detected phone movement. */
@Composable
private fun MotionOverlay(mvx: Float, mvy: Float, ax: Float, ay: Float, modifier: Modifier) {
    Canvas(modifier) {
        val c = center
        val guide = Color.White.copy(alpha = 0.35f)
        drawLine(guide, Offset(c.x - 30f, c.y), Offset(c.x + 30f, c.y), 2f)
        drawLine(guide, Offset(c.x, c.y - 30f), Offset(c.x, c.y + 30f), 2f)
        // core axis (dashed feel via two segments)
        val len = min(size.width, size.height) * 0.42f
        drawLine(Teal.copy(alpha = 0.55f), Offset(c.x - ax * len, c.y - ay * len), Offset(c.x + ax * len, c.y + ay * len), 3f)
        drawCircle(Teal, 7f, Offset(c.x + ax * len, c.y + ay * len))
        val m = hypot(mvx, mvy)
        if (m > 0.01f) {
            val k = (len * 0.9f) * (min(m, 1f) / m)
            val end = Offset(c.x + mvx * k, c.y + mvy * k)
            drawLine(Amber, c, end, 8f, cap = StrokeCap.Round)
            drawCircle(Amber, 12f, end)
        }
    }
}

@Composable
private fun CameraPreview(analyzer: ImageAnalysis.Analyzer, modifier: Modifier, onCamera: (Camera) -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val executor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(ctx)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            val p = future.get(); provider = p
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            @Suppress("DEPRECATION")
            val analysis = ImageAnalysis.Builder()
                .setTargetResolution(Size(960, 1280))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build().also { it.setAnalyzer(executor, analyzer) }
            runCatching {
                p.unbindAll()
                onCamera(p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis))
            }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { provider?.unbindAll(); executor.shutdown() }
    }
    AndroidView({ previewView }, modifier)
}
