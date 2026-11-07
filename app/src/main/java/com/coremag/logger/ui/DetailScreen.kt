package com.coremag.logger.ui

import android.graphics.BitmapFactory
import android.graphics.Matrix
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ShowChart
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.coremag.logger.LoggerViewModel
import com.coremag.logger.export.ExportFormat
import com.coremag.logger.export.Exporter
import com.coremag.logger.model.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.max

enum class OverlayStyle { GRAPH, DIGITS, BOTH }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(vm: LoggerViewModel, id: String, onBack: () -> Unit, onPaywall: () -> Unit) {
    val raw = vm.session(id) ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val access by vm.billing.access.collectAsStateWithLifecycle()
    val s = remember(raw, access) { vm.visible(raw) }
    val fit = remember(s) { DepthFit(s) }
    var tab by remember { mutableIntStateOf(0) }
    var showExport by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val calApplied = tr("cal_applied"); val calNone = tr("cal_none_set")

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(s.holeId + if (s.boxId.isNotBlank()) " · ${s.boxId}" else "")
                        Text(String.format(Locale.US, "%.2f – %.2f m", s.startDepth, s.endDepth) +
                            if (s.project.isNotBlank()) " · ${s.project}" else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("back")) } },
                actions = {
                    IconButton(onClick = {
                        if (!access.feo) onPaywall() else {
                            val c = vm.activeCalibration
                            if (c != null) vm.update(raw.copy(calibration = c))
                            Toast.makeText(ctx, if (c != null) calApplied else calNone, Toast.LENGTH_SHORT).show()
                        }
                    }) { Icon(Icons.Filled.Science, tr("apply_cal")) }
                    IconButton(onClick = { showEdit = true }) { Icon(Icons.Filled.Straighten, tr("edit_meterage")) }
                    IconButton(onClick = { showDelete = true }) { Icon(Icons.Filled.DeleteOutline, tr("delete")) }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { if (access.allowed) showExport = true else onPaywall() },
                icon = { Icon(Icons.Filled.IosShare, null) }, text = { Text(tr("export")) }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad)) {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                listOf(
                    "tab_log" to Icons.AutoMirrored.Filled.ShowChart, "tab_images" to Icons.Filled.Image,
                    "tab_lith" to Icons.Filled.Terrain, "tab_data" to Icons.Filled.TableChart
                ).forEachIndexed { i, (t, ic) ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(tr(t), maxLines = 1) }, icon = { Icon(ic, null) })
                }
            }
            when (tab) {
                0 -> LogTab(s, fit)
                1 -> ImagesTab(vm, s, fit)
                2 -> LithologyTab(vm, raw)
                else -> DataTab(s, fit)
            }
        }
    }

    if (showExport) ExportSheet(vm, s) { showExport = false }
    if (showEdit) EditMeterageDialog(s, onDismiss = { showEdit = false }) { a, b -> vm.update(raw.copy(startDepth = a, endDepth = b)); showEdit = false }
    if (showDelete) AlertDialog(
        onDismissRequest = { showDelete = false },
        title = { Text(tr("delete_q")) },
        text = { Text(tr("delete_body", s.holeId + " " + String.format(Locale.US, "%.2f–%.2f m", s.startDepth, s.endDepth))) },
        confirmButton = { TextButton(onClick = { showDelete = false; vm.delete(s.id); onBack() }) { Text(tr("delete"), color = Danger) } },
        dismissButton = { TextButton(onClick = { showDelete = false }) { Text(tr("cancel")) } }
    )
}

@Composable
private fun fitText(fit: DepthFit): String {
    val (k, a) = fit.methodKey
    return tr("depth_fit", if (a.isEmpty()) tr(k) else tr(k, a))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LogTab(s: Session, fit: DepthFit) {
    var ch by remember { mutableStateOf(Channel.F) }
    val channels = remember(s) { Channel.available(s.calibration) }
    val depths = remember(s, fit) { s.samples.map { fit.depth(it) } }
    val values = remember(s, ch) { s.samples.map { ch.value(it, s.calibration) } }
    val st = remember(values) { values.filter { it.isFinite() }.stats() }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            channels.forEach { c ->
                FilterChip(selected = ch == c, onClick = { ch = c }, label = { Text(tr("ch_" + c.name)) },
                    leadingIcon = { Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).background(Color(c.color))) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatChip(tr("st_min"), st.min, ch.unit, false, Modifier.weight(1f))
            StatChip(tr("st_max"), st.max, ch.unit, false, Modifier.weight(1f))
            StatChip(tr("st_mean"), st.mean, ch.unit, false, Modifier.weight(1f))
            StatChip(tr("st_std"), st.std, ch.unit, true, Modifier.weight(1f))
        }
        Text(fitText(fit), style = MaterialTheme.typography.bodySmall,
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
private fun StatChip(label: String, v: Float, unit: String, fine: Boolean, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(String.format(Locale.US, if (fine) "%.3f" else "%.2f", v), style = MaterialTheme.typography.titleSmall, fontFamily = Mono)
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
        val st = s.samples.map { ch.value(it, s.calibration) }.filter { it.isFinite() }.stats()
        val pad = max(if (ch == Channel.FEO) 0.05f else 0.2f, (st.max - st.min) * 0.05f); (st.min - pad) to (st.max + pad)
    }
    if (snaps.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(tr("no_photos"), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp, 10.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Segmented(OverlayStyle.entries, style, { tr("ov_" + it.name) }) { style = it }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Channel.available(s.calibration).filter { it != Channel.INC }.forEach { c ->
                        FilterChip(selected = ch == c, onClick = { ch = c }, label = { Text(tr("ch_" + c.name)) })
                    }
                }
            }
        }
        items(snaps, key = { it.file }) { sn ->
            SnapshotCard(vm.imageFile(s, sn), Overlay.curve(s, fit, sn, ch, range.first, range.second), sn, ch, style, s)
        }
    }
}

/**
 * One core photo with the log drawn over the interval it covers.
 * The photo and the curve are shown rotated 90° clockwise from the camera frame.
 */
@Composable
private fun SnapshotCard(file: File, curve: OverlayCurve, sn: Snapshot, ch: Channel, style: OverlayStyle, s: Session) {
    val img by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val src = BitmapFactory.decodeFile(file.path) ?: return@runCatching null
                val m = Matrix().apply { postRotate(90f) }
                val rot = android.graphics.Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
                if (rot != src) src.recycle()
                rot.asImageBitmap()
            }.getOrNull()
        }
    }
    // rotate 90° clockwise: (x, y) -> (1 - y, x)
    val pts = remember(curve) { curve.points.map { (x, y) -> (1f - y) to x } }
    val near = remember(s, sn) { s.samples.minByOrNull { kotlin.math.abs(it.t - sn.t) } }
    val aspect = if (sn.w > 0 && sn.h > 0) sn.h.toFloat() / sn.w else 4f / 3f
    ElevatedCard(shape = RoundedCornerShape(20.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(aspect).background(Color.Black)) {
            img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                ?: CircularProgressIndicator(Modifier.align(Alignment.Center))
            if (style != OverlayStyle.DIGITS && pts.size > 1) {
                Canvas(Modifier.fillMaxSize()) {
                    val p = Path()
                    pts.forEachIndexed { i, (x, y) ->
                        if (i == 0) p.moveTo(x * size.width, y * size.height) else p.lineTo(x * size.width, y * size.height)
                    }
                    drawPath(p, Color.Black.copy(alpha = 0.6f), style = Stroke(9f, join = StrokeJoin.Round))
                    drawPath(p, Color(ch.color), style = Stroke(4.5f, join = StrokeJoin.Round))
                    val a = pts.first(); val b = pts.last()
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
                    s.calibration?.let { Text(String.format(Locale.US, "FeO %.2f wt%%", it.feo(sn.f)), color = Color(0xFFE5534B), fontFamily = Mono) }
                    near?.let {
                        Text(String.format(Locale.US, "X %.1f  Y %.1f  Z %.1f", it.x, it.y, it.z), color = Color.White.copy(alpha = 0.85f),
                            fontFamily = Mono, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("covers", String.format(Locale.US, "%.3f", minOf(curve.depthA, curve.depthB)), String.format(Locale.US, "%.3f", maxOf(curve.depthA, curve.depthB))),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("ch_" + ch.name), style = MaterialTheme.typography.bodySmall, color = Color(ch.color))
        }
    }
}

@Composable
private fun LithologyTab(vm: LoggerViewModel, s: Session) {
    val lo = minOf(s.startDepth, s.endDepth); val hi = maxOf(s.startDepth, s.endDepth)
    val list = s.lithology.sortedBy { it.from }
    var editing by remember { mutableStateOf<Int?>(null) }   // index in list, -1 = new
    LazyColumn(contentPadding = PaddingValues(16.dp, 10.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (list.isEmpty()) item {
            Text(tr("lith_empty"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        itemsIndexed(list) { i, l ->
            ElevatedCard(onClick = { editing = i }, shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(String.format(Locale.US, "%.2f", l.from), fontFamily = Mono, style = MaterialTheme.typography.labelLarge)
                        Text(String.format(Locale.US, "%.2f", l.to), fontFamily = Mono, style = MaterialTheme.typography.labelLarge)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(l.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item {
            OutlinedButton(onClick = { editing = -1 }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text(tr("lith_add"))
            }
        }
    }
    editing?.let { idx ->
        val cur = list.getOrNull(idx)
        val defFrom = cur?.from ?: (list.lastOrNull()?.to ?: lo)
        LithDialog(
            cur ?: LithInterval(defFrom, hi, ""),
            canDelete = cur != null,
            onDismiss = { editing = null },
            onDelete = { vm.update(s.copy(lithology = list.filterIndexed { k, _ -> k != idx })); editing = null }
        ) { n ->
            val newList = if (cur == null) list + n else list.mapIndexed { k, v -> if (k == idx) n else v }
            vm.update(s.copy(lithology = newList.sortedBy { it.from })); editing = null
        }
    }
}

@Composable
private fun LithDialog(init: LithInterval, canDelete: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (LithInterval) -> Unit) {
    var a by remember { mutableStateOf(String.format(Locale.US, "%.2f", init.from)) }
    var b by remember { mutableStateOf(String.format(Locale.US, "%.2f", init.to)) }
    var t by remember { mutableStateOf(init.text) }
    val va = a.replace(',', '.').toDoubleOrNull(); val vb = b.replace(',', '.').toDoubleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("tab_lith")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(a, { a = it }, label = { Text(tr("from_m")) }, singleLine = true, isError = va == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    OutlinedTextField(b, { b = it }, label = { Text(tr("to_m")) }, singleLine = true, isError = vb == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                }
                OutlinedTextField(t, { t = it }, label = { Text(tr("lith_text")) }, minLines = 3, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = va != null && vb != null && va != vb && t.isNotBlank(),
                onClick = { onSave(LithInterval(minOf(va!!, vb!!), maxOf(va, vb), t.trim())) }) { Text(tr("save")) }
        },
        dismissButton = {
            Row {
                if (canDelete) TextButton(onClick = onDelete) { Text(tr("delete"), color = Danger) }
                TextButton(onClick = onDismiss) { Text(tr("cancel")) }
            }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DataTab(s: Session, fit: DepthFit) {
    val rows = remember(s, fit) { s.samples.map { fit.depth(it) to it }.sortedBy { it.first } }
    val head = MaterialTheme.colorScheme.surfaceContainerHighest
    val cal = s.calibration
    val header = listOf(tr("th_depth"), "F µT", "X", "Y", "Z", "Incl°") + if (cal != null) listOf("FeO%") else listOf("Tilt°")
    LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
        stickyHeader {
            Row(Modifier.fillMaxWidth().background(head).padding(horizontal = 12.dp, vertical = 8.dp)) {
                header.forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1) }
            }
        }
        items(rows) { (d, x) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)) {
                listOf(
                    String.format(Locale.US, "%.3f", d), String.format(Locale.US, "%.2f", x.f),
                    String.format(Locale.US, "%.1f", x.x), String.format(Locale.US, "%.1f", x.y),
                    String.format(Locale.US, "%.1f", x.z), String.format(Locale.US, "%.1f", x.inc),
                    if (cal != null) String.format(Locale.US, "%.2f", cal.feo(x.f)) else String.format(Locale.US, "%.1f", x.tilt)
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
        title = { Text(tr("refit_title")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("refit_body"), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(a, { a = it }, label = { Text(tr("from_m")) }, singleLine = true, isError = va == null)
                OutlinedTextField(b, { b = it }, label = { Text(tr("to_m")) }, singleLine = true, isError = vb == null || vb == va)
            }
        },
        confirmButton = { TextButton(enabled = va != null && vb != null && va != vb, onClick = { onSave(va!!, vb!!) }) { Text(tr("apply")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("cancel")) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(vm: LoggerViewModel, s: Session, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val chosen = remember { mutableStateListOf(ExportFormat.CSV, ExportFormat.LAS, ExportFormat.PDF, ExportFormat.JPG) }
    var busy by remember { mutableStateOf(false) }
    val exporter = remember { Exporter(ctx, vm.repo) }
    val lang = LocalLang.current

    fun doExport(save: Boolean) {
        busy = true
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { exporter.export(s, chosen.toSet()) } }
            result.onSuccess { files ->
                if (save) {
                    val where = withContext(Dispatchers.IO) { exporter.saveToDownloads(files, s) }
                    Toast.makeText(ctx, I18n.get(lang, "saved_to", files.size, where), Toast.LENGTH_LONG).show()
                } else exporter.share(files)
                onDismiss()
            }.onFailure { Toast.makeText(ctx, I18n.get(lang, "export_failed", it.message), Toast.LENGTH_LONG).show() }
            busy = false
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Text(tr("export"), style = MaterialTheme.typography.titleLarge)
            Text(tr("export_body", String.format(Locale.US, "%.2f–%.2f", s.startDepth, s.endDepth)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ExportFormat.entries.groupBy { it.group }.forEach { (group, fmts) ->
                Text(tr(group), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
                fmts.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { if (f in chosen) chosen.remove(f) else chosen.add(f) }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = f in chosen, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tr("fmt_" + f.name), style = MaterialTheme.typography.bodyLarge)
                            Text("." + f.suffix.substringAfterLast('.'), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { doExport(true) }, enabled = chosen.isNotEmpty() && !busy, modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(Icons.Filled.Download, null); Spacer(Modifier.width(6.dp)); Text(tr("save_downloads"), maxLines = 1)
                }
                Button(onClick = { doExport(false) }, enabled = chosen.isNotEmpty() && !busy, modifier = Modifier.weight(1f).height(52.dp)) {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else { Icon(Icons.Filled.Share, null); Spacer(Modifier.width(6.dp)); Text(tr("share"), maxLines = 1) }
                }
            }
        }
    }
}
