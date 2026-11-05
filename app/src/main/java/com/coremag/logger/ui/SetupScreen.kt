package com.coremag.logger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.coremag.logger.LoggerViewModel
import com.coremag.logger.model.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(vm: LoggerViewModel, onBack: () -> Unit, onStart: (Session) -> Unit) {
    val base = remember { vm.draft ?: vm.newDraft() }
    var hole by remember { mutableStateOf(base.holeId) }
    var project by remember { mutableStateOf(base.project) }
    var box by remember { mutableStateOf(base.boxId) }
    var operator by remember { mutableStateOf(base.operator) }
    var notes by remember { mutableStateOf(base.notes) }
    var start by remember { mutableStateOf(base.startDepth.toString()) }
    var end by remember { mutableStateOf(base.endDepth.toString()) }
    var decl by remember { mutableStateOf(base.declination.toString()) }
    var mode by remember { mutableStateOf(base.mode) }
    var source by remember { mutableStateOf(base.depthSource) }
    var axis by remember { mutableStateOf(base.axis) }
    var hz by remember { mutableIntStateOf(base.sampleHz) }
    var snap by remember { mutableDoubleStateOf(base.snapStep) }

    val s0 = start.replace(',', '.').toDoubleOrNull()
    val s1 = end.replace(',', '.').toDoubleOrNull()
    val dcl = decl.replace(',', '.').toDoubleOrNull()
    val valid = hole.isNotBlank() && s0 != null && s1 != null && s0 != s1 && dcl != null

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("setup_title")) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("back")) } }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(
                    onClick = {
                        onStart(base.copy(
                            holeId = hole.trim(), project = project.trim(), boxId = box.trim(), operator = operator.trim(), notes = notes.trim(),
                            startDepth = s0!!, endDepth = s1!!, declination = dcl!!, mode = mode,
                            depthSource = source, axis = axis, sampleHz = hz, snapStep = snap
                        ))
                    },
                    enabled = valid,
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).height(54.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text(tr("continue_logging"))
                }
            }
        }
    ) { pad ->
        Column(
            Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SectionTitle(tr("sec_run"))
            OutlinedTextField(project, { project = it }, label = { Text(tr("project")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(hole, { hole = it }, label = { Text(tr("hole_id")) }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(box, { box = it }, label = { Text(tr("box_run")) }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField(tr("from_m"), start, { start = it }, s0 != null, Modifier.weight(1f))
                NumberField(tr("to_m"), end, { end = it }, s1 != null && s1 != s0, Modifier.weight(1f))
            }
            Text(tr("fit_hint"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(operator, { operator = it }, label = { Text(tr("operator")) }, singleLine = true, modifier = Modifier.fillMaxWidth())

            SectionTitle(tr("sec_orientation"))
            OrientationMode.entries.forEach { m ->
                val enabled = when (m) {
                    OrientationMode.GYRO_LOCKED -> vm.engine.hasGyroOrientation
                    OrientationMode.FUSED -> vm.engine.hasFused
                    else -> true
                }
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth().selectable(selected = mode == m, enabled = enabled) { mode = m },
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.outlinedCardColors(
                        containerColor = if (mode == m) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                        else MaterialTheme.colorScheme.surface
                    )
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                        RadioButton(selected = mode == m, onClick = null, enabled = enabled)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(tr("mode_" + m.name) + if (!enabled) tr("not_on_phone") else "", style = MaterialTheme.typography.titleSmall)
                            Text(tr("mode_" + m.name + "_d"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            NumberField(tr("declination"), decl, { decl = it }, dcl != null, Modifier.fillMaxWidth())
            Text(tr("decl_hint"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            SectionTitle(tr("sec_movement"))
            Label(tr("depth_from"))
            Segmented(DepthSource.entries, source, { tr("src_" + it.name) }) { source = it }
            Label(tr("axis_label"))
            Segmented(CoreAxis.entries, axis, { tr("axis_" + it.name) }) { axis = it }
            Label(tr("sample_rate"))
            Segmented(listOf(5, 10, 20, 50), hz, { "$it Hz" }) { hz = it }
            Label(tr("photo_every"))
            Segmented(listOf(0.25, 0.5, 1.0), snap, { tr("frame_unit", it.toString()) }) { snap = it }

            SectionTitle(tr("sec_notes"))
            OutlinedTextField(notes, { notes = it }, label = { Text(tr("notes_hint")) }, minLines = 2, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun SectionTitle(t: String) = Text(t, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Label(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun NumberField(label: String, v: String, on: (String) -> Unit, ok: Boolean, modifier: Modifier) =
    OutlinedTextField(
        v, on, label = { Text(label) }, singleLine = true, isError = !ok, modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Segmented(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, o ->
            SegmentedButton(
                selected = o == selected, onClick = { onSelect(o) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size)
            ) { Text(label(o), maxLines = 1, style = MaterialTheme.typography.labelMedium) }
        }
    }
}
