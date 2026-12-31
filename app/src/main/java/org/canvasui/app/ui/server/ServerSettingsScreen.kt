package org.canvasui.app.ui.server

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.canvasui.app.backend.ComfyManagerClient
import org.canvasui.app.core.model.AuthType
import org.canvasui.app.core.model.ConnectionStatus
import org.canvasui.app.core.model.CustomHeader
import org.canvasui.app.core.model.ServerProfile
import org.canvasui.app.data.ThemePreference
import org.canvasui.app.ui.StudioUiState
import org.canvasui.app.ui.WorkspaceViewModel
import org.canvasui.app.ui.styles.copyToClipboard
import org.canvasui.app.ui.theme.StudioColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSettingsScreen(
    uiState: StudioUiState,
    viewModel: WorkspaceViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var editingProfile by remember { mutableStateOf<ServerProfile?>(null) }
    val diag = uiState.diagnostics

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Servers & Diagnostics") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refreshServerDiagnostics) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh diagnostics")
                    }
                    IconButton(onClick = { editingProfile = ServerProfile(name = "New Server", baseUrl = "http://192.168.1.100:8188") }) {
                        Icon(Icons.Default.Add, contentDescription = "Add server")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("Saved ComfyUI Servers", style = MaterialTheme.typography.titleSmall)
            }

            items(uiState.settings.servers, key = { it.id }) { profile ->
                val isActive = profile.id == uiState.settings.activeServerId
                val dotColor = if (isActive) {
                    when (diag.status) {
                        ConnectionStatus.CONNECTED -> StudioColors.ReadyGreen
                        ConnectionStatus.CONNECTING -> StudioColors.WarningAmber
                        ConnectionStatus.ERROR -> StudioColors.ErrorRed
                        ConnectionStatus.DISCONNECTED -> MaterialTheme.colorScheme.outline
                    }
                } else MaterialTheme.colorScheme.outlineVariant

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.connectToServer(profile) }
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(dotColor))
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(profile.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(profile.normalizedBaseUrl(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (profile.authType != AuthType.NONE || profile.trustSelfSignedTls) {
                                Text(
                                    buildList {
                                        if (profile.authType != AuthType.NONE) add("Auth: ${profile.authType.name}")
                                        if (profile.trustSelfSignedTls) add("Self-signed TLS")
                                    }.joinToString(" • "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        IconButton(onClick = { editingProfile = profile }) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit server")
                        }
                        if (uiState.settings.servers.size > 1) {
                            IconButton(onClick = { viewModel.deleteServerProfile(profile.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete server", tint = StudioColors.ErrorRed)
                            }
                        }
                    }
                }
            }

            // Diagnostics Card
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Server Diagnostics", style = MaterialTheme.typography.titleSmall)
                        Text(diag.statusMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        diag.systemStats?.let { stats ->
                            Text("ComfyUI: ${stats.comfyVersion.ifBlank { "unknown" }} • OS: ${stats.os}", style = MaterialTheme.typography.bodySmall)
                            stats.devices.forEach { dev ->
                                Text(
                                    "${dev.name} — ${"%.1f".format(dev.vramFreeGb)} / ${"%.1f".format(dev.vramTotalGb)} GB VRAM free",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                        Text("ComfyUI-Manager API: ${diag.managerCapability.label}", style = MaterialTheme.typography.bodySmall)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (diag.hasCanvasUiHelper) "CanvasUI Helper: Connected (v${diag.helperVersion ?: "1.0"})"
                                else "CanvasUI Helper: Not Installed (optional)",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (diag.hasCanvasUiHelper) StudioColors.ReadyGreen else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!diag.hasCanvasUiHelper) {
                                TextButton(onClick = {
                                    copyToClipboard(context, ComfyManagerClient.helperInstallInstructions())
                                }) {
                                    Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Copy Setup")
                                }
                            }
                        }
                        if (diag.status == ConnectionStatus.CONNECTED) {
                            val m = diag.models
                            Text(
                                "Checkpoints: ${m.checkpoints.size} • Diffusion: ${m.diffusionModels.size} • Text Encoders: ${m.textEncoders.size} • VAEs: ${m.vaes.size} • LoRAs: ${m.loras.size} • ControlNets: ${m.controlNets.size} • Upscalers: ${m.upscalers.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (diag.customNodeStatuses.isNotEmpty()) {
                item {
                    Text("Krita AI Diffusion Custom Nodes", style = MaterialTheme.typography.titleSmall)
                }
                items(diag.customNodeStatuses, key = { it.node.folder }) { st ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (st.installed) Icons.Default.CheckCircle else Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = if (st.installed) StudioColors.ReadyGreen else StudioColors.WarningAmber,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "${st.node.name}${if (st.node.isOptional) " (Optional)" else ""}",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(st.node.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (!st.installed) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { viewModel.installCustomNodeOnServer(st.node) }) {
                                        Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Install")
                                    }
                                    OutlinedButton(onClick = {
                                        copyToClipboard(context, ComfyManagerClient.buildCustomNodeFallbackCommands(listOf(st.node)))
                                    }) {
                                        Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("git clone")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (!uiState.installStatusMessage.isNullOrBlank()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(uiState.installStatusMessage, style = MaterialTheme.typography.bodySmall)
                            if (!uiState.pendingFallbackGuidance.isNullOrBlank()) {
                                Text(uiState.pendingFallbackGuidance, style = MaterialTheme.typography.labelSmall)
                            }
                            if (!uiState.pendingFallbackCommands.isNullOrBlank()) {
                                TextButton(onClick = { copyToClipboard(context, uiState.pendingFallbackCommands) }) {
                                    Text("Copy Shell Command")
                                }
                            }
                        }
                    }
                }
            }

            // Theme & Display Settings
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Display & Appearance", style = MaterialTheme.typography.titleSmall)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Keep Screen Awake", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Prevent screen dimming and timeout while app is open",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = uiState.settings.keepScreenOn,
                                onCheckedChange = viewModel::setKeepScreenOn
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Auto-Save Drafts", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Automatically save edits and restore your canvas on reopen",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = uiState.settings.autoSaveEnabled,
                                onCheckedChange = viewModel::setAutoSaveEnabled
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(ThemePreference.entries) { pref ->
                                FilterChip(
                                    selected = uiState.settings.themePreference == pref,
                                    onClick = { viewModel.setThemePreference(pref) },
                                    label = { Text(pref.label) }
                                )
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    editingProfile?.let { initial ->
        ServerProfileDialog(
            initial = initial,
            onDismiss = { editingProfile = null },
            onSave = { updated ->
                viewModel.saveServerProfile(updated, setActive = true)
                editingProfile = null
            }
        )
    }
}

@Composable
private fun ServerProfileDialog(
    initial: ServerProfile,
    onDismiss: () -> Unit,
    onSave: (ServerProfile) -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var url by remember { mutableStateOf(initial.baseUrl) }
    var authType by remember { mutableStateOf(initial.authType) }
    var bearer by remember { mutableStateOf(initial.bearerToken) }
    var basicUser by remember { mutableStateOf(initial.basicUsername) }
    var basicPass by remember { mutableStateOf(initial.basicPassword) }
    var customHeaderName by remember { mutableStateOf(initial.customHeaders.firstOrNull()?.name.orEmpty()) }
    var customHeaderVal by remember { mutableStateOf(initial.customHeaders.firstOrNull()?.value.orEmpty()) }
    var trustTls by remember { mutableStateOf(initial.trustSelfSignedTls) }
    var hfToken by remember { mutableStateOf(initial.hfToken) }
    var civitaiToken by remember { mutableStateOf(initial.civitaiToken) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ComfyUI Server") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Profile Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Server URL") }, placeholder = { Text("http://192.168.1.100:8188") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                Text("Authentication", style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(AuthType.entries) { a ->
                        FilterChip(selected = authType == a, onClick = { authType = a }, label = { Text(a.name) })
                    }
                }

                when (authType) {
                    AuthType.NONE -> Unit
                    AuthType.BEARER -> {
                        OutlinedTextField(
                            value = bearer,
                            onValueChange = { bearer = it },
                            label = { Text("Bearer Token") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    AuthType.BASIC -> {
                        OutlinedTextField(value = basicUser, onValueChange = { basicUser = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(
                            value = basicPass,
                            onValueChange = { basicPass = it },
                            label = { Text("Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    AuthType.CUSTOM_HEADERS -> {
                        OutlinedTextField(value = customHeaderName, onValueChange = { customHeaderName = it }, label = { Text("Header Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = customHeaderVal, onValueChange = { customHeaderVal = it }, label = { Text("Header Value") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("Trust self-signed HTTPS", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = trustTls, onCheckedChange = { trustTls = it })
                }

                Text("Download Tokens (optional, for CanvasUI Helper)", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(
                    value = hfToken,
                    onValueChange = { hfToken = it },
                    label = { Text("HuggingFace Token") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = civitaiToken,
                    onValueChange = { civitaiToken = it },
                    label = { Text("CivitAI API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val headers = if (authType == AuthType.CUSTOM_HEADERS && customHeaderName.isNotBlank()) {
                    listOf(CustomHeader(customHeaderName.trim(), customHeaderVal))
                } else emptyList()
                onSave(
                    initial.copy(
                        name = name.ifBlank { "ComfyUI" },
                        baseUrl = url.trim(),
                        authType = authType,
                        bearerToken = bearer,
                        basicUsername = basicUser,
                        basicPassword = basicPass,
                        customHeaders = headers,
                        trustSelfSignedTls = trustTls,
                        hfToken = hfToken.trim(),
                        civitaiToken = civitaiToken.trim()
                    )
                )
            }) { Text("Save & Connect") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
