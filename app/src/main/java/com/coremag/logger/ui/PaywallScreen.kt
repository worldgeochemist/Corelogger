package com.coremag.logger.ui

import android.widget.Toast
import androidx.activity.ComponentActivity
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.coremag.logger.LoggerViewModel
import com.coremag.logger.billing.AccessState
import com.coremag.logger.billing.BillingEvent
import com.coremag.logger.billing.Plan

/** Trial / subscription status on the home screen. */
@Composable
fun AccessCard(vm: LoggerViewModel, onPaywall: () -> Unit) {
    val a by vm.billing.access.collectAsStateWithLifecycle()
    val (color, text) = when (a.state) {
        AccessState.SUBSCRIBED -> Ok to tr("acc_sub", a.daysLeft)
        AccessState.TRIAL -> Amber to tr("acc_trial", a.daysLeft)
        AccessState.EXPIRED -> Danger to tr("acc_expired")
    }
    Surface(onClick = onPaywall, shape = RoundedCornerShape(18.dp), color = color.copy(alpha = 0.14f)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (a.state == AccessState.SUBSCRIBED) Icons.Filled.Verified else Icons.Filled.WorkspacePremium, null, tint = color)
            Spacer(Modifier.width(12.dp))
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (a.state != AccessState.SUBSCRIBED) Text(tr("subscribe_short"), color = color, fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaywallScreen(vm: LoggerViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val a by vm.billing.access.collectAsStateWithLifecycle()
    val busy by vm.billing.busy.collectAsStateWithLifecycle()
    val event by vm.billing.event.collectAsStateWithLifecycle()
    val lang = LocalLang.current
    LaunchedEffect(event) {
        val key = when (event) {
            BillingEvent.NONE -> null
            BillingEvent.NO_BAZAAR -> "bill_no_bazaar"
            BillingEvent.CONNECT_FAILED -> "bill_connect_failed"
            BillingEvent.PURCHASE_OK -> "bill_ok"
            BillingEvent.PURCHASE_CANCELED -> "bill_canceled"
            BillingEvent.PURCHASE_FAILED -> "bill_failed"
            BillingEvent.RESTORED -> "bill_restored"
            BillingEvent.NOT_FOUND -> "bill_not_found"
        }
        if (key != null) { Toast.makeText(ctx, I18n.get(lang, key), Toast.LENGTH_LONG).show(); vm.billing.clearEvent() }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("pw_title")) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("back")) } }
            )
        }
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            val (color, status) = when (a.state) {
                AccessState.SUBSCRIBED -> Ok to tr("acc_sub", a.daysLeft)
                AccessState.TRIAL -> Amber to tr("acc_trial", a.daysLeft)
                AccessState.EXPIRED -> Danger to tr("acc_expired")
            }
            Surface(shape = RoundedCornerShape(20.dp), color = color.copy(alpha = 0.14f)) {
                Text(status, Modifier.fillMaxWidth().padding(16.dp), style = MaterialTheme.typography.titleMedium,
                    color = color, textAlign = TextAlign.Center)
            }

            ElevatedCard(shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(tr("pw_plan"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Text(tr("pw_price"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold)
                    Text(tr("pw_trial_note", Plan.TRIAL_DAYS), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider()
                    listOf("pw_f1", "pw_f2", "pw_f3", "pw_f4").forEach { k ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(Teal), contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = Color(0xFF05201C))
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(tr(k), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }

            Button(
                onClick = { (ctx as? ComponentActivity)?.let { vm.billing.subscribe(it) } },
                enabled = !busy && a.state != AccessState.SUBSCRIBED,
                modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(18.dp)
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else { Icon(Icons.Filled.ShoppingCart, null); Spacer(Modifier.width(8.dp)); Text(tr("pw_buy")) }
            }
            OutlinedButton(
                onClick = { vm.billing.refresh(userAsked = true) }, enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(18.dp)
            ) { Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(8.dp)); Text(tr("pw_restore")) }
            Text(tr("pw_footer"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
}
