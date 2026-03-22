package com.acfleming.autotexter.ui.main

import android.Manifest
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.acfleming.autotexter.ui.theme.AutoTexterTheme
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import androidx.compose.foundation.layout.navigationBarsPadding

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AutoTexterTheme {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                ) {
                    AutoTexterApp()
                }
            }
        }
    }
}

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun AutoTexterApp(vm: MainViewModel = viewModel()) {
    val screen by vm.screen.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val permissionsState = rememberMultiplePermissionsState(
        listOf(Manifest.permission.SEND_SMS)
    )

    LaunchedEffect(Unit) {
        if (!permissionsState.allPermissionsGranted)
            permissionsState.launchMultiplePermissionRequest()
    }

    when (val s = screen) {
        is Screen.CsvPicker -> CsvPickerScreen(
            permissionsGranted = permissionsState.allPermissionsGranted,
            permissionsState = permissionsState,
            onFileSelected = { uri -> vm.onCsvSelected(uri) },
            onError = { msg -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() }
        )

        is Screen.ColumnMapping -> ColumnMappingScreen(
            parseResult = s.parseResult,
            onConfirm = { phoneHeader -> vm.onColumnMappingConfirmed(s.parseResult, phoneHeader) }
        )

        is Screen.Compose -> ComposeScreen(
            contactCount = s.contacts.size,
            placeholders = s.placeholders,
            permissionsGranted = permissionsState.allPermissionsGranted,
            onSend = { template -> vm.onSendClicked(s.contacts, template) },
            onPickNewCsv = { vm.onReset() },
            // ── NEW: pass the ViewModel so ComposeScreen can load a file
            vm = vm
        )

        is Screen.Preview -> PreviewScreen(
            previewMessage = s.previewMessage,
            contactCount = s.contacts.size,
            unusedPlaceholders = s.unusedPlaceholders,
            onConfirm = { vm.onConfirmSend(s.contacts, s.template) },
            onBack = { vm.onBackToCompose() }
        )

        is Screen.Sending -> SendingScreen(
            progress = s.progress,
            onReset = { vm.onReset() }
        )

        is Screen.FailureDialog -> {
            SendingScreen(progress = s.progress, onReset = null)
            FailureDialogOverlay(
                contactName = s.failedContact.phone,
                errorMessage = s.errorMessage,
                onContinue = {
                    val mutableProgress = s.progress.toMutableList()
                    val resumeIndex = s.progress.indexOfFirst {
                        it.contact.phone == s.failedContact.phone
                    } + 1
                    vm.onContinueAfterFailure(mutableProgress, s.template, resumeIndex)
                },
                onStop = { vm.onStopSending(s.progress) }
            )
        }
    }
}

// ── CSV Picker Screen ─────────────────────────────────────────────────────────

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun CsvPickerScreen(
    permissionsGranted: Boolean,
    permissionsState: com.google.accompanist.permissions.MultiplePermissionsState,
    onFileSelected: (android.net.Uri) -> Unit,
    onError: (String) -> Unit
) {
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) onFileSelected(uri)
        else onError("No file selected")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            "AutoTexter",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold
        )

        Spacer(Modifier.height(8.dp))

        Text(
            "Send personalised SMS messages to a list of contacts.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(40.dp))

        if (!permissionsGranted) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "SMS permissions are required to send messages.",
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.height(16.dp))
        }

        Button(
            onClick = {
                if (permissionsGranted) launcher.launch("text/*")
                else permissionsState.launchMultiplePermissionRequest()
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (permissionsGranted) "Select CSV File" else "Grant SMS Permission")
        }
    }
}

// ── Column Mapping Screen ─────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColumnMappingScreen(
    parseResult: com.acfleming.autotexter.data.local.CsvParseResult,
    onConfirm: (String: String) -> Unit
) {
    var selectedHeader by remember {
        mutableStateOf(parseResult.detectedPhoneHeader ?: parseResult.headers.first())
    }
    var dropdownExpanded by remember { mutableStateOf(false) }
    val autoDetected = parseResult.detectedPhoneHeader != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Map Columns", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (autoDetected)
                    MaterialTheme.colorScheme.primaryContainer
                else
                    MaterialTheme.colorScheme.secondaryContainer
            )
        ) {
            Text(
                if (autoDetected)
                    "Phone number column auto-detected: \"${parseResult.detectedPhoneHeader}\". Confirm below or select a different column."
                else
                    "Could not auto-detect a phone number column. Please select one below.",
                modifier = Modifier.padding(12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = if (autoDetected)
                    MaterialTheme.colorScheme.onPrimaryContainer
                else
                    MaterialTheme.colorScheme.onSecondaryContainer
            )
        }

        Text("Phone number column:", style = MaterialTheme.typography.labelLarge)

        ExposedDropdownMenuBox(
            expanded = dropdownExpanded,
            onExpandedChange = { dropdownExpanded = it }
        ) {
            OutlinedTextField(
                value = selectedHeader,
                onValueChange = {},
                readOnly = true,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = dropdownExpanded) },
                modifier = Modifier
                    .menuAnchor()
                    .fillMaxWidth()
            )
            ExposedDropdownMenu(
                expanded = dropdownExpanded,
                onDismissRequest = { dropdownExpanded = false }
            ) {
                parseResult.headers.forEach { header ->
                    DropdownMenuItem(
                        text = { Text(header) },
                        onClick = {
                            selectedHeader = header
                            dropdownExpanded = false
                        }
                    )
                }
            }
        }

        Text("Preview (first 3 rows):", style = MaterialTheme.typography.labelLarge)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    parseResult.headers.forEach { h ->
                        Text(
                            h,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                HorizontalDivider()
                parseResult.rows.take(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        parseResult.headers.forEach { h ->
                            Text(
                                row[h] ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.weight(1f))

        Button(
            onClick = { onConfirm(selectedHeader) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Confirm & Continue")
        }
    }
}

// ── Compose Screen ────────────────────────────────────────────────────────────

@Composable
fun ComposeScreen(
    contactCount: Int,
    placeholders: List<String>,
    permissionsGranted: Boolean,
    onSend: (String) -> Unit,
    onPickNewCsv: () -> Unit,
    vm: MainViewModel
) {
    val context = LocalContext.current

    var template by remember {
        mutableStateOf("Hi [${placeholders.firstOrNull() ?: "name"}], ")
    }

    // ── NEW: file picker for loading a message template from disk ─────────────
    val templateFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val text = vm.readTemplateFile(uri)
            if (text != null) template = text
            else Toast.makeText(context, "Could not read file", Toast.LENGTH_SHORT).show()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Compose Message", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

        Text(
            "$contactCount contacts loaded.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (placeholders.isNotEmpty()) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "Available placeholders:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        placeholders.joinToString("  ") { "[$it]" },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "These will be replaced with each contact's values when the message is sent.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        OutlinedTextField(
            value = template,
            onValueChange = { template = it },
            label = { Text("Message") },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp),
            minLines = 4
        )

        // ── NEW: Load from file button ────────────────────────────────────────
        OutlinedButton(
            onClick = { templateFileLauncher.launch("text/*") },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Load Message from File")
        }

        if (!permissionsGranted) {
            Text(
                "SMS permissions required.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }

        Spacer(Modifier.weight(1f))

        Button(
            onClick = { onSend(template) },
            modifier = Modifier.fillMaxWidth(),
            enabled = permissionsGranted && template.isNotBlank()
        ) {
            Text("Preview & Send to $contactCount Contacts")
        }

        OutlinedButton(
            onClick = onPickNewCsv,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Load Different CSV")
        }
    }
}

// ── Preview Screen ────────────────────────────────────────────────────────────

@Composable
fun PreviewScreen(
    previewMessage: String,
    contactCount: Int,
    unusedPlaceholders: List<String>,
    onConfirm: () -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            "Preview Message",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )

        Text(
            "This is how your message will look for the first contact. " +
            "All $contactCount messages will be sent if you confirm.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // ── NEW: unused-placeholder warning ───────────────────────────────────
        if (unusedPlaceholders.isNotEmpty()) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "⚠ Unused placeholders",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "The following columns from your CSV were not used in the message: " +
                        unusedPlaceholders.joinToString(", ") { "[$it]" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Go back to edit if this was unintentional.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer
            )
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "Message preview:",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    previewMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

        Spacer(Modifier.weight(1f))

        Button(
            onClick = onConfirm,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Confirm & Send to $contactCount Contacts")
        }

        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Go Back & Edit")
        }
    }
}

// ── Sending Screen ────────────────────────────────────────────────────────────

@Composable
fun SendingScreen(
    progress: List<ContactSendState>,
    onReset: (() -> Unit)?
) {
    val sent    = progress.count { it.status == SendStatus.SENT }
    val failed  = progress.count { it.status == SendStatus.FAILED }
    val pending = progress.count { it.status == SendStatus.PENDING }
    val done    = pending == 0

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            if (done) "Complete" else "Sending…",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )

        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("✓ $sent sent", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            if (failed > 0) Text("✗ $failed failed", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            if (pending > 0) Text("$pending pending", color = Color.Gray, style = MaterialTheme.typography.bodyMedium)
        }

        if (!done) {
            LinearProgressIndicator(
                progress = { if (progress.isEmpty()) 0f else sent.toFloat() / progress.size },
                modifier = Modifier.fillMaxWidth()
            )
        }

        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(progress) { _, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.contact.phone, style = MaterialTheme.typography.bodyMedium)
                        if (item.status == SendStatus.FAILED && item.errorMessage != null) {
                            Text(
                                item.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    when (item.status) {
                        SendStatus.SENT    -> Text("✓", color = MaterialTheme.colorScheme.primary)
                        SendStatus.FAILED  -> Text("✗", color = MaterialTheme.colorScheme.error)
                        SendStatus.PENDING -> CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                }
                HorizontalDivider()
            }
        }

        if (done && onReset != null) {
            Button(onClick = onReset, modifier = Modifier.fillMaxWidth()) {
                Text("Start Over")
            }
        }
    }
}

// ── Failure Dialog ────────────────────────────────────────────────────────────

@Composable
fun FailureDialogOverlay(
    contactName: String,
    errorMessage: String,
    onContinue: () -> Unit,
    onStop: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Message Failed") },
        text = {
            Column {
                Text("Failed to send to $contactName.")
                Spacer(Modifier.height(8.dp))
                Text(errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
                Text("Would you like to continue sending to the remaining contacts?")
            }
        },
        confirmButton = {
            TextButton(onClick = onContinue) { Text("Continue") }
        },
        dismissButton = {
            TextButton(onClick = onStop) { Text("Stop") }
        }
    )
}
