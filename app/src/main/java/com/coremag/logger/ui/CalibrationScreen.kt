package com.coremag.logger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.coremag.logger.LoggerViewModel
import com.coremag.logger.model.Calibration
import com.coremag.logger.model.Standard
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalibrationScreen(vm: LoggerViewModel, onBack: () -> Unit) {
    DisposableEffect(Unit) { vm.engine.start(); onDispose { vm.engine.stop() } }
    val live by vm.engine.reading.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }

    var name by remember { mutableStateOf("STD-${vm.standards.size + 1}") }
    var feo by remember { mutableStateOf("") }
    var f by remember { mutableStateOf("") }
    val feoV = feo.replace(',', '.').toDoubleOrNull()
    val fV = f.replace(',', '.').toDoubleOrNull()
    val cal = Calibration.fit(vm.standards)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("calibration")) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("back")) } }
            )
        }
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).imePadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { Text(tr("cal_intro"), style = MaterialTheme.typography.bodyMedium) }
            item {
                ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(tr("live_f", String.format(Locale.US, "%.2f", live.f)),
                            style = MaterialTheme.typography.titleLarge, fontFamily = Mono, color = Amber)
                        OutlinedTextField(name, { name = it }, label = { Text(tr("std_name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                feo, { feo = it }, label = { Text(tr("std_feo")) }, singleLine = true, isError = feo.isNotEmpty() && feoV == null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                f, { f = it }, label = { Text(tr("std_f")) }, singleLine = true, isError = f.isNotEmpty() && fV == null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilledTonalButton(
                                onClick = {
                                    reading = true
                                    scope.launch {
                                        f = String.format(Locale.US, "%.3f", vm.readMeanF())
                                        reading = false
                                    }
                                },
                                enabled = !reading, modifier = Modifier.weight(1f)
                            ) {
                                if (reading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Icon(Icons.Filled.Sensors, null)
                                Spacer(Modifier.width(6.dp))
                                Text(if (reading) tr("reading") else tr("read_now"), maxLines = 1)
                            }
                            Button(
                                onClick = {
                                    vm.updateStandards(vm.standards + Standard(name.trim().ifBlank { "STD" }, feoV!!, fV!!))
                                    name = "STD-${vm.standards.size + 1}"; feo = ""; f = ""
                                },
                                enabled = feoV != null && fV != null, modifier = Modifier.weight(1f)
                            ) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text(tr("add_std"), maxLines = 1) }
                        }
                    }
                }
            }
            item {
                ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (cal == null) {
                            Text(tr("need_two"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text(cal.equation, style = MaterialTheme.typography.titleMedium, fontFamily = Mono, fontWeight = FontWeight.SemiBold)
                            Text(tr("fit_result", String.format(Locale.US, "%.4f", cal.r2), cal.standards.size), fontFamily = Mono)
                            CalPlot(cal, Modifier.fillMaxWidth().height(180.dp))
                        }
                        Text(tr("cal_warn"), style = MaterialTheme.typography.bodySmall, color = Amber)
                    }
                }
            }
            itemsIndexed(vm.standards) { i, st ->
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(st.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Text(String.format(Locale.US, "FeO %.2f%%   F %.2f µT", st.feo, st.f), fontFamily = Mono,
                            style = MaterialTheme.typography.bodySmall)
                        IconButton(onClick = { vm.updateStandards(vm.standards.filterIndexed { k, _ -> k != i }) }) {
                            Icon(Icons.Filled.DeleteOutline, tr("delete"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalPlot(cal: Calibration, modifier: Modifier) {
    val axis = MaterialTheme.colorScheme.outline
    Canvas(modifier) {
        val xs = cal.standards.map { it.f }; val ys = cal.standards.map { it.feo }
        val x0 = xs.min(); val x1 = xs.max().let { if (it - x0 < 1e-6) x0 + 1 else it }
        val yLo = minOf(ys.min(), cal.a + cal.b * x0, cal.a + cal.b * x1)
        val yHi = maxOf(ys.max(), cal.a + cal.b * x0, cal.a + cal.b * x1).let { if (it - yLo < 1e-6) yLo + 1 else it }
        val pad = 16.dp.toPx()
        fun px(x: Double) = pad + ((x - x0) / (x1 - x0)).toFloat() * (size.width - 2 * pad)
        fun py(y: Double) = size.height - pad - ((y - yLo) / (yHi - yLo)).toFloat() * (size.height - 2 * pad)
        drawRect(axis, Offset(pad, pad), androidx.compose.ui.geometry.Size(size.width - 2 * pad, size.height - 2 * pad), style = Stroke(1.5f))
        drawLine(Teal, Offset(px(x0), py(cal.a + cal.b * x0)), Offset(px(x1), py(cal.a + cal.b * x1)), 4f)
        cal.standards.forEach { drawCircle(Amber, 7.dp.toPx() / 1.5f, Offset(px(it.f), py(it.feo))) }
    }
}
