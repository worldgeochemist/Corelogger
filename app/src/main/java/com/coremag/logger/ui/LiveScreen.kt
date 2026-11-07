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
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.coremag.logger.LoggerViewModel
import com.coremag.logger.camera.FocusController
import com.coremag.logger.camera.FocusMode
import com.coremag.logger.model.OrientationMode
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.Executors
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
    var focus by remember { mutableStateOf<FocusController?>(null) }
    var focusTick by remember { mutableIntStateOf(0) }
    var tapAt by remember { mutableStateOf<Offset?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var confirmStop by remember { mutableStateOf(false) }
    var zeroMsg by remember { mutableStateOf<String?>(null) }
    val needZero = d.mode == OrientationMode.GYRO_LOCKED && !vm.engine.headingZeroed
    val northSet = tr("north_set"); val gyroNotReady = tr("gyro_not_ready")

    // Macro focus as soon as the camera is bound
    LaunchedEffect(camera) {
        camera?.let { c -> focus = FocusController(c).also { it.macro() }; focusTick++ }
    }
    LaunchedEffect(tapAt) { if (tapAt != null) { delay(1200); tapAt = null } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(d.holeId + if (d.boxId.isNotBlank()) " · ${d.boxId}" else "", style = MaterialTheme.typography.titleMedium)
                        Text(String.format(Locale.US, "%.2f → %.2f m · ", d.startDepth, d.endDepth) + tr("mode_" + d.mode.name),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !vm.recording) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("back")) }
                },
                actions = {
                    IconButton(onClick = { torch = !torch; camera?.cameraControl?.enableTorch(torch) }) {
                        Icon(if (torch) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff, tr("torch"))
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
                            zeroMsg = if (vm.engine.zeroHeading()) northSet else gyroNotReady
                        }, enabled = !vm.recording) { Icon(Icons.Filled.Explore, null); Spacer(Modifier.width(6.dp)); Text(tr("zero_north")) }
                    }
                    FilledTonalIconButton(onClick = { vm.snapshotNow() }, enabled = vm.recording && camOk) {
                        Icon(Icons.Filled.PhotoCamera, tr("photo_now"))
                    }
                    Spacer(Modifier.weight(1f))
                    if (!vm.recording) {
                        Button(
                            onClick = { vm.startRecording() }, enabled = r.oriented && !needZero,
                            shape = RoundedCornerShape(28.dp), modifier = Modifier.height(56.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Color.White)
                        ) { Icon(Icons.Filled.FiberManualRecord, null); Spacer(Modifier.width(8.dp)); Text(tr("record")) }
                    } else {
                        Button(onClick = { confirmStop = true }, shape = RoundedCornerShape(28.dp), modifier = Modifier.height(56.dp)) {
                            Icon(Icons.Filled.Stop, null); Spacer(Modifier.width(8.dp)); Text(tr("stop_fit"))
                        }
                    }
                }
            }
        }
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // The camera view keeps a left-to-right layout in every language so the overlays match the image.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(24.dp)).background(Color.Black)
                        .pointerInput(focus) {
                            detectTapGestures { off ->
                                val f = focus; val pv = previewView
                                if (f != null && pv != null) {
                                    f.tap(pv.meteringPointFactory.createPoint(off.x, off.y))
                                    tapAt = off; focusTick++
                                }
                            }
                        }
                ) {
                    if (camOk) CameraPreview(vm.analyzer, Modifier.fillMaxSize(), { previewView = it }) { camera = it }
                    else Text(tr("cam_perm"), color = Color.White, modifier = Modifier.align(Alignment.Center).padding(24.dp))
                    MotionOverlay(mvx, mvy, d.axis.sx, d.axis.sy, tapAt, Modifier.fillMaxSize())
                    Column(
                        Modifier.align(Alignment.TopStart).padding(12.dp).clip(RoundedCornerShape(16.dp))
                            .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(tr("total_f"), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                        Text(String.format(Locale.US, unit.fmt, r.f * unit.k) + " " + unit.label,
                            color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, fontFamily = Mono)
                        vm.activeCalibration?.let {
                            Text(String.format(Locale.US, "FeO %.2f wt%%", it.feo(r.f)), color = Amber, fontFamily = Mono,
                                style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    Column(
                        Modifier.align(Alignment.TopEnd).padding(12.dp).clip(RoundedCornerShape(12.dp))
                            .background(Color.Black.copy(alpha = 0.55f)).padding(8.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        Text(String.format(Locale.US, "%+.3f fr", pos), color = Color.White, fontFamily = Mono, style = MaterialTheme.typography.labelLarge)
                        Text(if (dir.isNaN()) tr("still") else tr("move_dir", String.format(Locale.US, "%03.0f", dir)),
                            color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
                        LinearProgressIndicator(progress = { quality }, modifier = Modifier.width(64.dp).padding(top = 4.dp),
                            color = if (quality > 0.55f) Ok else Amber, trackColor = Color.White.copy(alpha = 0.2f))
                    }
                    // focus controls
                    key(focusTick) {
                        FocusBar(focus, Modifier.align(Alignment.CenterEnd).padding(end = 10.dp)) { focusTick++ }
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
                            Text("● " + tr("rec", String.format(Locale.US, "%02d:%02d", vm.elapsed.toInt() / 60, vm.elapsed.toInt() % 60),
                                vm.sampleCount, vm.snapshotCount), color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            Text(tr("tap_hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            zeroMsg?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            if (needZero) InfoBanner(tr("need_zero"))
            if (r.accuracy < 2 && r.f > 0) InfoBanner(tr("need_calib"))

            ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("level_frame"), style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ValueTile(tr("ch_X"), r.x, unit, Color(0xFF4F9DFF), Modifier.weight(1f))
                        ValueTile(tr("ch_Y"), r.y, unit, Color(0xFF3CCB7F), Modifier.weight(1f))
                        ValueTile(tr("ch_Z"), r.z, unit, Color(0xFFB57BFF), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ValueTile(tr("tile_h"), r.h, unit, Teal, Modifier.weight(1f))
                        AngleTile(tr("tile_inc"), r.inc, Modifier.weight(1f))
                        AngleTile(tr("tile_dec"), r.dec, Modifier.weight(1f))
                    }
                    Text(tr("raw_axes", String.format(Locale.US, "%.2f, %.2f, %.2f", r.mx, r.my, r.mz)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = Mono)
                }
            }

            ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    BubbleLevel(r.pitch, r.roll, Modifier.size(96.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val tilt = hypot(r.pitch, r.roll)
                        Text(if (tilt < 2f) tr("level") else tr("tilted", String.format(Locale.US, "%.1f", tilt)),
                            style = MaterialTheme.typography.titleSmall, color = if (tilt < 2f) Ok else Amber)
                        Text(tr("pitch_roll", String.format(Locale.US, "%+.1f", r.pitch), String.format(Locale.US, "%+.1f", r.roll)),
                            fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
                        Text(tr("heading", String.format(Locale.US, "%05.1f", r.azimuth), if (d.declination != 0.0) tr("true_n") else tr("mag_n")),
                            fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
                        Text(tr("acc_" + r.accuracy.coerceIn(0, 3)), style = MaterialTheme.typography.bodySmall,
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
            title = { Text(tr("stop_q")) },
            text = {
                Text(tr("stop_body", vm.sampleCount, vm.snapshotCount,
                    String.format(Locale.US, "%.2f", d.startDepth), String.format(Locale.US, "%.2f", d.endDepth)))
            },
            confirmButton = { TextButton(onClick = { confirmStop = false; onFinished(vm.stopRecording()) }) { Text(tr("stop_save")) } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text(tr("keep_logging")) } }
        )
    }
}

/** Vertical focus bar on the camera view: − / mode / + and the current mode. */
@Composable
private fun FocusBar(f: FocusController?, modifier: Modifier, changed: () -> Unit) {
    if (f == null) return
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (f.mode == FocusMode.FIXED) {
            Text(tr("focus_fixed"), color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(6.dp))
            return@Column
        }
        IconButton(onClick = { f.step(nearer = true); changed() }, enabled = f.canManual) {
            Icon(Icons.Filled.Add, "+", tint = Color.White)
        }
        val label = when (f.mode) {
            FocusMode.MACRO -> tr("focus_macro"); FocusMode.AUTO -> tr("focus_auto")
            FocusMode.TAP -> tr("focus_tap"); FocusMode.MANUAL -> tr("focus_manual"); FocusMode.FIXED -> ""
        }
        TextButton(onClick = {
            if (f.mode == FocusMode.MACRO) f.auto() else f.macro(); changed()
        }, contentPadding = PaddingValues(horizontal = 6.dp)) {
            Text(label, color = if (f.mode == FocusMode.MACRO) Amber else Color.White, style = MaterialTheme.typography.labelSmall)
        }
        f.distanceCm?.let {
            Text(tr("focus_dist", String.format(Locale.US, "%.0f", it)), color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.labelSmall)
        }
        IconButton(onClick = { f.step(nearer = false); changed() }, enabled = f.canManual) {
            Icon(Icons.Filled.Remove, "−", tint = Color.White)
        }
    }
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
        Text(label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
        Text(String.format(Locale.US, unit.fmt, v * unit.k), style = MaterialTheme.typography.titleMedium, fontFamily = Mono, maxLines = 1)
        Text(unit.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AngleTile(label: String, v: Float, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(String.format(Locale.US, "%+.1f", v), style = MaterialTheme.typography.titleMedium, fontFamily = Mono)
        Text(tr("deg"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Crosshair, core-axis guide, detected-movement arrow and the tap-to-focus ring. */
@Composable
private fun MotionOverlay(mvx: Float, mvy: Float, ax: Float, ay: Float, tap: Offset?, modifier: Modifier) {
    Canvas(modifier) {
        val c = center
        val guide = Color.White.copy(alpha = 0.35f)
        drawLine(guide, Offset(c.x - 30f, c.y), Offset(c.x + 30f, c.y), 2f)
        drawLine(guide, Offset(c.x, c.y - 30f), Offset(c.x, c.y + 30f), 2f)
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
        tap?.let { drawCircle(Color.White, 34.dp.toPx(), it, style = Stroke(3.dp.toPx())) }
    }
}

@Composable
private fun CameraPreview(
    analyzer: ImageAnalysis.Analyzer, modifier: Modifier,
    onView: (PreviewView) -> Unit, onCamera: (Camera) -> Unit
) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val executor = remember { Executors.newSingleThreadExecutor() }
    LaunchedEffect(previewView) { onView(previewView) }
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
