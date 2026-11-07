package com.coremag.logger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.coremag.logger.LoggerViewModel
import com.coremag.logger.model.DepthFit
import com.coremag.logger.model.Session
import com.coremag.logger.model.stats
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: LoggerViewModel, onNew: () -> Unit, onOpen: (String) -> Unit,
    onAbout: () -> Unit, onCalibration: () -> Unit, onPaywall: () -> Unit
) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var showLang by remember { mutableStateOf(false) }
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = {
                    Column {
                        Text(tr("app_name"))
                        Text(tr("home_sub"), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = {
                    IconButton(onClick = onCalibration) { Icon(Icons.Filled.Science, tr("calibration")) }
                    IconButton(onClick = { showLang = true }) { Icon(Icons.Filled.Language, tr("language")) }
                    IconButton(onClick = onAbout) { Icon(Icons.Filled.Info, tr("about")) }
                },
                scrollBehavior = scroll
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNew,
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(tr("new_log")) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        }
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 4.dp, 16.dp, pad.calculateBottomPadding() + 100.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { AccessCard(vm, onPaywall) }
            item { SensorStatusCard(vm) }
            if (vm.loaded && vm.sessions.isEmpty()) item { EmptyState() }
            if (vm.sessions.isNotEmpty()) item {
                Text(tr("logs"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            }
            items(vm.sessions, key = { it.id }) { s -> SessionCard(s) { onOpen(s.id) } }
        }
    }
    if (showLang) LanguageDialog(vm) { showLang = false }
}

@Composable
private fun SensorStatusCard(vm: LoggerViewModel) {
    val e = vm.engine
    ElevatedCard(shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Sensors, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(tr("sensors"), style = MaterialTheme.typography.titleSmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(tr("pill_mag"), e.hasMagnetometer)
                StatusPill(tr("pill_gyro"), e.hasGyroOrientation)
                StatusPill(tr("pill_fusion"), e.hasFused)
            }
            Text(if (e.hasMagnetometer) e.magnetometerInfo else tr("no_mag"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            vm.activeCalibration?.let {
                Text(it.equation, style = MaterialTheme.typography.bodySmall, fontFamily = Mono, color = Amber)
            }
        }
    }
}

@Composable
fun StatusPill(label: String, ok: Boolean) {
    Surface(shape = RoundedCornerShape(50), color = (if (ok) Ok else Danger).copy(alpha = 0.16f)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Cancel, null, Modifier.size(14.dp), tint = if (ok) Ok else Danger)
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
private fun EmptyState() {
    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.Straighten, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(12.dp))
        Text(tr("empty_title"), style = MaterialTheme.typography.titleMedium)
        Text(tr("empty_body"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center)
    }
}

@Composable
private fun SessionCard(s: Session, onClick: () -> Unit) {
    val st = remember(s) { s.samples.map { it.f }.stats() }
    val fit = remember(s) { DepthFit(s) }
    val ordered = remember(s) {
        s.samples.sortedBy { fit.depth(it) }.map { it.f }
            .let { l -> if (l.size > 200) l.filterIndexed { i, _ -> i % (l.size / 200 + 1) == 0 } else l }
    }
    ElevatedCard(onClick = onClick, shape = RoundedCornerShape(20.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(m(s.startDepth), style = MaterialTheme.typography.labelLarge, fontFamily = Mono, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Icon(Icons.Filled.ArrowDownward, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(m(s.endDepth), style = MaterialTheme.typography.labelLarge, fontFamily = Mono, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(s.holeId + if (s.boxId.isNotBlank()) " · ${s.boxId}" else "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (s.project.isNotBlank()) Text(s.project, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                Text(SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(s.createdAt)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Text(tr("card_stats", String.format(Locale.US, "%.1f", st.min), String.format(Locale.US, "%.1f", st.max), st.n, s.snapshots.size),
                    style = MaterialTheme.typography.bodySmall)
            }
            Sparkline(ordered, Amber, Modifier.width(72.dp).height(44.dp))
        }
    }
}

private fun m(v: Double) = String.format(Locale.US, "%.2f", v)
