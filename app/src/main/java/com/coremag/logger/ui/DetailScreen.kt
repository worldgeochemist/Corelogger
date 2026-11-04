package com.coremag.logger.ui

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.coremag.logger.LoggerViewModel
import com.coremag.logger.export.ExportFormat
import com.coremag.logger.export.Exporter
import com.coremag.logger.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.max

enum class OverlayStyle(val label: String) { GRAPH("Graph"), DIGITS("Digits"), BOTH("Both") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(vm: LoggerViewModel, id: String, onBack: () -> Unit) {
    val s = vm.session(id) ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val fit = remember(s) { DepthFit(s) }
    var tab by remember { mutableIntStateOf(0) }
    var showExport by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(s.holeId + if (s.boxId.isNotBlank()) " · ${s.boxId}" else "")
                        Text(String.format(Locale.US, "%.2f – %.2f m", s.startDepth, s.endDepth),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { showEdit = true }) { Icon(Icons.Filled.Straighten, "Edit meterage") }
                    IconButton(onClick = { showDelete = true }) { Icon(Icons.Filled.DeleteOutline, "Delete") }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showExport = true },
                icon = { Icon(Icons.Filled.IosShare, null) }, text = { Text("Export") }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad)) {
            TabRow(selectedTabIndex = tab) {
                listOf("Log" to Icons.Filled.ShowChart, "Core images" to Icons.Filled.Image, "Data" to Icons.Filled.TableChart)
                    .forEachIndexed { i, (t, ic) ->
                        Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }, icon = { Icon(ic, null) })
                    }
            }
            when (tab) {
                0 -> LogTab(s, fit)
                1 -> ImagesTab(vm, s, fit)
                else -> DataTab(s, fit)
            }
        }
    }

    if (showExport) ExportSheet(vm, s) { showExport = false }
    if (showEdit) EditMeterageDialog(s, onDismiss = { showEdit = false }) { a, b -> vm.update(s.copy(startDepth = a, endDepth = b)); showEdit = false }
    if (showDelete) AlertDialog(
        onDismissRequest = { showDelete = false },
        title = { Text("Delete this log?") },
        text = { Text("Samples and photos for ${s.holeId} ${String.format(Locale.US, "%.2f–%.2f m", s.startDepth, s.endDepth)} will be removed from the phone.") },
        confirmButton = { TextButton(onClick = { showDelete = false; vm.delete(s.id); onBack() }) { Text("Delete", color = Danger) } },
        dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LogTab(s: Session, fit: DepthFit) {
    var ch by remember { mutableStateOf(Channel.F) }
    val depths = remember(s, fit) { s.samples.map { fit.depth(it) } }
    val values = remember(s, ch) { s.samples.map { ch.get(it) } }
    val st = remember(values) { values.filter { it.isFinite() }.stats() }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Channel.entries.forEach { c ->
                FilterChip(selected = ch == c, onClick = { ch = c }, label = { Text(c.label) },
                    leadingIcon = { Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).background(Color(c.color))) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatChip("min", st.min, ch.unit, Modifier.weight(1f))
            StatChip("max", st.max, ch.unit, Modifier.weight(1f))
            StatChip("mean", st.mean, ch.unit, Modifier.weight(1f))
            StatChip("std", st.std, ch.unit, Modifier.weight(1f))
        }
        Text("Depth fit: ${fit.method}", style = MaterialTheme.typography.bodySmall,
            color = if (fit.cameraFallback) Amber else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp))
        ElevatedCard(Modifier.fillMaxWidth().weight(1f).padding(bottom = 88.dp), shape = RoundedCornerShape(20.dp)) {
            ProfileChart(
                depths, values, Color(ch.color), ch.unit, s.startDepth, s.endDepth,
                Modifier.fillMaxSize().padding(10.dp), markers = s.snapshots.map { fit.depth(it) }
            )
        }
    }
}

@Composable
private fun StatChip(label: String, v: Float, unit: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(String.format(Locale.US, if (label == "std") "%.3f" else "%.2f", v), style = MaterialTheme.typography.titleSmall, fontFamily = Mono)
        Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImagesTab(vm: LoggerViewModel, s: Session, fit: DepthFit) {
    var style by remember { mutableStateOf(OverlayStyle.BOTH) }
    var ch by remember { mutableStateOf(Channel.F) }
    val snaps = remember(s, fit) { s.snapshots.sortedBy { fit.depth(it) } }
    val range = remember(s, ch) {
        val st = s.samples.map { ch.get(it) }.filter { it.isFinite() }.stats()
        val pad = max(0.2f, (st.max - st.min) * 0.05f); (st.min - pad) to (st.max + pad)
    }
    if (snaps.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text("No photos in this log. Photos are taken automatically as the camera moves along the core.",
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp, 10.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Segmented(OverlayStyle.entries, style, { it.label }) { style = it }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Channel.F, Channel.X, Channel.Y, Channel.Z, Channel.H).forEach { c ->
                        FilterChip(selected = ch == c, onClick = { ch = c }, label = { Text(c.label) })
                    }
                }
            }
        }
        items(snaps, key = { it.file }) { sn ->
            SnapshotCard(vm.imageFile(s, sn), Overlay.curve(s, fit, sn, ch, range.first, range.second), sn, ch, style, s, fit)
        }
    }
}

@Composable
private fun SnapshotCard(
    file: File, curve: OverlayCurve, sn: Snapshot, ch: Channel, style: OverlayStyle, s: Session, fit: DepthFit
) {
    val img by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inSampleSize = 1 }
                BitmapFactory.decodeFile(file.path, o)?.asImageBitmap()
            }.getOrNull()
        }
    }
    val near = remember(s, sn) { s.samples.minByOrNull { kotlin.math.abs(it.t - sn.t) } }
    val aspect = if (sn.w > 0 && sn.h > 0) sn.w.toFloat() / sn.h else 3f / 4f
    ElevatedCard(shape = RoundedCornerShape(20.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(aspect).background(Color.Black)) {
            img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                ?: CircularProgressIndicator(Modifier.align(Alignment.Center))
            if (style != OverlayStyle.DIGITS && curve.points.size > 1) {
                Canvas(Modifier.fillMaxSize()) {
                    val p = Path()
                    curve.points.forEachIndexed { i, (x, y) ->
                        if (i == 0) p.moveTo(x * size.width, y * size.height) else p.lineTo(x * size.width, y * size.height)
                    }
                    drawPath(p, Color.Black.copy(alpha = 0.6f), style = Stroke(9f, join = StrokeJoin.Round))
                    drawPath(p, Color(ch.color), style = Stroke(4.5f, join = StrokeJoin.Round))
                    // scale guides at 0 and 100 % of the value range
                    val a = curve.points.first(); val b = curve.points.last()
                    drawCircle(Color.White, 6f, Offset(a.first * size.width, a.second * size.height))
                    drawCircle(Color.White, 6f, Offset(b.first * size.width, b.second * size.height))
                }
            }
            if (style != OverlayStyle.GRAPH) {
                Column(
                    Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(14.dp))
                        .background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(String.format(Locale.US, "%.3f m", curve.depthCenter), color = Color.White, fontWeight = FontWeight.SemiBold, fontFamily = Mono)
                    Text(String.format(Locale.US, "F  %.2f µT", sn.f), color = Amber, fontFamily = Mono)
                    near?.let {
                        Text(String.format(Locale.US, "X %.1f  Y %.1f  Z %.1f", it.x, it.y, it.z), color = Color.White.copy(alpha = 0.85f),
                            fontFamily = Mono, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(String.format(Locale.US, "Covers ≈ %.3f – %.3f m", minOf(curve.depthA, curve.depthB), maxOf(curve.depthA, curve.depthB)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(ch.label, style = MaterialTheme.typography.bodySmall, color = Color(ch.color))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DataTab(s: Session, fit: DepthFit) {
    val rows = remember(s, fit) { s.samples.map { fit.depth(it) to it }.sortedBy { it.first } }
    val head = MaterialTheme.colorScheme.surfaceContainerHighest
    LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
        stickyHeader {
            Row(Modifier.fillMaxWidth().background(head).padding(horizontal = 12.dp, vertical = 8.dp)) {
                listOf("Depth m", "F µT", "X", "Y", "Z", "Incl°", "Tilt°").forEach {
                    Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
        }
        items(rows) { (d, x) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)) {
                listOf(
                    String.format(Locale.US, "%.3f", d), String.format(Locale.US, "%.2f", x.f),
                    String.format(Locale.US, "%.1f", x.x), String.format(Locale.US, "%.1f", x.y),
                    String.format(Locale.US, "%.1f", x.z), String.format(Locale.US, "%.1f", x.inc),
                    String.format(Locale.US, "%.1f", x.tilt)
                ).forEachIndexed { i, t ->
                    Text(t, Modifier.weight(1f), fontFamily = Mono, style = MaterialTheme.typography.bodySmall,
                        color = if (i == 1) Amber else MaterialTheme.colorScheme.onSurface)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        }
    }
}

@Composable
private fun EditMeterageDialog(s: Session, onDismiss: () -> Unit, onSave: (Double, Double) -> Unit) {
    var a by remember { mutableStateOf(s.startDepth.toString()) }
    var b by remember { mutableStateOf(s.endDepth.toString()) }
    val va = a.replace(',', '.').toDoubleOrNull(); val vb = b.replace(',', '.').toDoubleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Re-fit to meterage") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Correct the start/end depth; every sample and photo is re-placed.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(a, { a = it }, label = { Text("Start depth (m)") }, singleLine = true, isError = va == null)
                OutlinedTextField(b, { b = it }, label = { Text("End depth (m)") }, singleLine = true, isError = vb == null || vb == va)
            }
        },
        confirmButton = { TextButton(enabled = va != null && vb != null && va != vb, onClick = { onSave(va!!, vb!!) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(vm: LoggerViewModel, s: Session, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val chosen = remember { mutableStateListOf(ExportFormat.CSV, ExportFormat.LAS, ExportFormat.PDF, ExportFormat.SVG, ExportFormat.STRIP) }
    var busy by remember { mutableStateOf(false) }
    val exporter = remember { Exporter(ctx, vm.repo) }

    fun doExport(save: Boolean) {
        busy = true
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { exporter.export(s, chosen.toSet()) } }
            result.onSuccess { files ->
                if (save) {
                    val where = withContext(Dispatchers.IO) { exporter.saveToDownloads(files, s) }
                    Toast.makeText(ctx, "Saved ${files.size} file(s) to $where", Toast.LENGTH_LONG).show()
                } else exporter.share(files)
                onDismiss()
            }.onFailure { Toast.makeText(ctx, "Export failed: ${it.message}", Toast.LENGTH_LONG).show() }
            busy = false
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Text("Export", style = MaterialTheme.typography.titleLarge)
            Text("Choose formats. Depths are fitted to ${String.format(Locale.US, "%.2f–%.2f m", s.startDepth, s.endDepth)}.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ExportFormat.entries.groupBy { it.group }.forEach { (group, fmts) ->
                Text(group, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
                fmts.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { if (f in chosen) chosen.remove(f) else chosen.add(f) }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = f in chosen, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.label, style = MaterialTheme.typography.bodyLarge)
                            Text("." + f.suffix.substringAfterLast('.'), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { doExport(true) }, enabled = chosen.isNotEmpty() && !busy, modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(Icons.Filled.Download, null); Spacer(Modifier.width(6.dp)); Text("Save to Downloads")
                }
                Button(onClick = { doExport(false) }, enabled = chosen.isNotEmpty() && !busy, modifier = Modifier.weight(1f).height(52.dp)) {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else { Icon(Icons.Filled.Share, null); Spacer(Modifier.width(6.dp)); Text("Share") }
                }
            }
        }
    }
}
