package com.coremag.logger.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.coremag.logger.LoggerViewModel

private const val INSTAGRAM = "https://www.instagram.com/worldgeochmist/"
private const val LINKEDIN =
    "https://www.linkedin.com/in/%E2%84%8B%F0%9D%92%B6%F0%9D%93%82%F0%9D%92%B9%E2%84%B4%F0%9D%93%81%F0%9D%93%81%F0%9D%92%B6%F0%9D%92%BD-%E2%84%9B%E2%84%AF%F0%9D%93%8F%F0%9D%92%B6%F0%9D%93%8F%F0%9D%92%B6%F0%9D%92%B9%E2%84%AF%F0%9D%92%BD-0438b241/"
private const val WHATSAPP = "https://wa.me/989188818557"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(vm: LoggerViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "1.0"
    }
    var showLang by remember { mutableStateOf(false) }
    fun open(url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("about")) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("back")) } }
            )
        }
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                Modifier.size(88.dp).clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Filled.Explore, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary) }
            Text(tr("app_name"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(tr("version", version), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tr("about_desc"), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)

            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Text(tr("follow_me"), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            LinkRow(tr("instagram"), "@worldgeochmist", Icons.Filled.PhotoCamera, Color(0xFFE1306C)) { open(INSTAGRAM) }
            LinkRow(tr("linkedin"), "linkedin.com/in/…-0438b241", Icons.Filled.Work, Color(0xFF0A66C2)) { open(LINKEDIN) }
            LinkRow(tr("whatsapp"), "+98 918 881 8557", Icons.Filled.Chat, Color(0xFF25D366)) { open(WHATSAPP) }

            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            OutlinedButton(onClick = { showLang = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Language, null); Spacer(Modifier.width(8.dp))
                Text(tr("language") + ": " + vm.lang.nativeName)
            }
        }
    }
    if (showLang) LanguageDialog(vm) { showLang = false }
}

@Composable
private fun LinkRow(title: String, sub: String, icon: ImageVector, color: Color, onClick: () -> Unit) {
    ElevatedCard(onClick = onClick, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(color), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun LanguageDialog(vm: LoggerViewModel, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("choose_language")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Lang.entries.forEach { l ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { vm.chooseLanguage(l); onDismiss() }.padding(vertical = 10.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = vm.lang == l, onClick = null)
                        Spacer(Modifier.width(10.dp))
                        Text(l.nativeName, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(tr("lang_note"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("done")) } }
    )
}
