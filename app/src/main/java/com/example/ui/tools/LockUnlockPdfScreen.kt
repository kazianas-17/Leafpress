package com.example.ui.tools

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.repository.DocumentRepository
import com.example.domain.model.RecentDocument
import com.example.ui.books.shareBookExternally
import com.example.ui.components.PdfPasswordPromptDialog
import com.leafpress.app.engine.PdfNativeBridge
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun LockUnlockPdfScreen(
    uriString: String,
    displayName: String,
    repository: DocumentRepository,
    onBack: () -> Unit,
    onOpenDocument: (RecentDocument) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    // 0 = Set Password, 1 = Remove Password
    var selectedTab by remember { mutableIntStateOf(0) }

    // Set Password state
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showNewPassword by remember { mutableStateOf(false) }
    var showConfirmPassword by remember { mutableStateOf(false) }
    var permissionsExpanded by remember { mutableStateOf(false) }
    var allowPrint by remember { mutableStateOf(true) }
    var allowCopy by remember { mutableStateOf(true) }
    var allowModify by remember { mutableStateOf(true) }

    // Remove Password state
    var unlockPassword by remember { mutableStateOf("") }
    var showUnlockPassword by remember { mutableStateOf(false) }
    var unlockInlineError by remember { mutableStateOf<String?>(null) }

    var isProcessing by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var outputFile by remember { mutableStateOf<File?>(null) }
    var outputDoc by remember { mutableStateOf<RecentDocument?>(null) }
    var outputSummary by remember { mutableStateOf("") }

    var sourceTempFile by remember { mutableStateOf<File?>(null) }
    var currentSourcePassword by remember { mutableStateOf("") }
    var showCurrentPasswordDialog by remember { mutableStateOf(false) }
    var currentPasswordDialogError by remember { mutableStateOf<String?>(null) }

    BackHandler(onBack = onBack)

    DisposableEffect(Unit) {
        onDispose {
            runCatching { sourceTempFile?.delete() }
        }
    }

    val saveSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { destUri ->
        val file = outputFile
        if (destUri != null && file != null) {
            scope.launch {
                val ok = PdfToolkitRunner.copyFileToSafUri(context, file, destUri)
                snackbarHostState.showSnackbar(
                    if (ok) "Saved PDF to device." else "Could not save PDF to selected location."
                )
            }
        }
    }

    val passwordsMismatch = confirmPassword.isNotEmpty() && newPassword != confirmPassword

    fun runSetPassword(existingPassword: String) {
        if (isProcessing) return
        if (newPassword.isEmpty()) {
            errorMessage = "Please enter a password."
            return
        }
        if (newPassword != confirmPassword) {
            errorMessage = "Passwords do not match."
            return
        }
        scope.launch {
            isProcessing = true
            errorMessage = null
            currentPasswordDialogError = null
            var candidateOut: File? = null
            try {
                val src = sourceTempFile?.takeIf { it.exists() }
                    ?: PdfToolkitRunner.copySourceUriToTempPdf(context, uriString).also {
                        sourceTempFile = it
                    }
                val out = PdfToolkitRunner.createExportFile(context, displayName, "locked")
                candidateOut = out

                val result = PdfNativeBridge.setPdfPassword(
                    inputFile = src,
                    outputFile = out,
                    currentPassword = existingPassword,
                    userPassword = newPassword,
                    ownerPassword = newPassword,
                    allowPrint = allowPrint,
                    allowCopy = allowCopy,
                    allowModify = allowModify
                )

                if (!result.ok) {
                    out.delete()
                    if (result.wrongPassword) {
                        currentPasswordDialogError = if (existingPassword.isEmpty()) {
                            null
                        } else {
                            "Incorrect password. Try again."
                        }
                        showCurrentPasswordDialog = true
                    } else {
                        errorMessage = result.error ?: "Could not protect PDF."
                    }
                    return@launch
                }

                showCurrentPasswordDialog = false
                currentPasswordDialogError = null
                currentSourcePassword = existingPassword
                val doc = PdfToolkitRunner.recordOutputPdf(repository, out, result.pageCount)
                outputFile = out
                outputDoc = doc
                outputSummary = "PDF encrypted and saved"
            } catch (e: Exception) {
                candidateOut?.delete()
                errorMessage = e.message ?: "Failed to protect PDF."
            } finally {
                isProcessing = false
            }
        }
    }

    fun runRemovePassword() {
        if (isProcessing) return
        if (unlockPassword.isEmpty()) {
            unlockInlineError = "Enter the PDF password."
            return
        }
        scope.launch {
            isProcessing = true
            errorMessage = null
            unlockInlineError = null
            var candidateOut: File? = null
            try {
                val src = sourceTempFile?.takeIf { it.exists() }
                    ?: PdfToolkitRunner.copySourceUriToTempPdf(context, uriString).also {
                        sourceTempFile = it
                    }
                val out = PdfToolkitRunner.createExportFile(context, displayName, "unlocked")
                candidateOut = out

                val result = PdfNativeBridge.removePdfPassword(
                    inputFile = src,
                    password = unlockPassword,
                    outputFile = out
                )

                if (!result.ok) {
                    out.delete()
                    if (result.wrongPassword) {
                        unlockInlineError = "Incorrect password"
                    } else {
                        errorMessage = result.error ?: "Could not remove password."
                    }
                    return@launch
                }

                val doc = PdfToolkitRunner.recordOutputPdf(repository, out, result.pageCount)
                outputFile = out
                outputDoc = doc
                outputSummary = "Unlocked copy saved without password"
            } catch (e: Exception) {
                candidateOut?.delete()
                errorMessage = e.message ?: "Failed to unlock PDF."
            } finally {
                isProcessing = false
            }
        }
    }

    Scaffold(
        topBar = { PdfToolTopBar(title = "Lock & Unlock PDF", onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .align(Alignment.TopCenter)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                PrimaryTabRow(selectedTabIndex = selectedTab) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = {
                            selectedTab = 0
                            errorMessage = null
                        },
                        text = { Text("Set Password") },
                        modifier = Modifier.testTag("lock_tab_set")
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = {
                            selectedTab = 1
                            errorMessage = null
                            unlockInlineError = null
                        },
                        text = { Text("Remove Password") },
                        modifier = Modifier.testTag("lock_tab_remove")
                    )
                }

                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    PdfToolSourceHeader(
                        displayName = displayName,
                        subtitle = if (selectedTab == 0) {
                            "Encrypt this PDF offline with password protection"
                        } else {
                            "Save a permanently unlocked copy of this PDF"
                        }
                    )

                    if (selectedTab == 0) {
                        OutlinedTextField(
                            value = newPassword,
                            onValueChange = {
                                newPassword = it
                                errorMessage = null
                            },
                            label = { Text("New password") },
                            singleLine = true,
                            visualTransformation = if (showNewPassword) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(
                                    onClick = { showNewPassword = !showNewPassword },
                                    modifier = Modifier.testTag("lock_new_password_toggle")
                                ) {
                                    Icon(
                                        imageVector = if (showNewPassword) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = if (showNewPassword) "Hide password" else "Show password"
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lock_new_password_input")
                        )

                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = {
                                confirmPassword = it
                                errorMessage = null
                            },
                            label = { Text("Confirm password") },
                            singleLine = true,
                            isError = passwordsMismatch,
                            supportingText = if (passwordsMismatch) {
                                {
                                    Text(
                                        text = "Passwords do not match",
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            } else null,
                            visualTransformation = if (showConfirmPassword) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(
                                    onClick = { showConfirmPassword = !showConfirmPassword },
                                    modifier = Modifier.testTag("lock_confirm_password_toggle")
                                ) {
                                    Icon(
                                        imageVector = if (showConfirmPassword) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = if (showConfirmPassword) "Hide password" else "Show password"
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lock_confirm_password_input")
                        )

                        // Collapsible Advanced Permissions
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { permissionsExpanded = !permissionsExpanded }
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                        .testTag("lock_permissions_header"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Advanced Permissions",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Icon(
                                        imageVector = if (permissionsExpanded) {
                                            Icons.Rounded.ExpandLess
                                        } else {
                                            Icons.Rounded.ExpandMore
                                        },
                                        contentDescription = if (permissionsExpanded) "Collapse" else "Expand"
                                    )
                                }

                                AnimatedVisibility(visible = permissionsExpanded) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                        PermissionSwitchRow(
                                            label = "Allow printing",
                                            checked = allowPrint,
                                            onCheckedChange = { allowPrint = it },
                                            testTag = "lock_perm_print"
                                        )
                                        PermissionSwitchRow(
                                            label = "Allow copying text",
                                            checked = allowCopy,
                                            onCheckedChange = { allowCopy = it },
                                            testTag = "lock_perm_copy"
                                        )
                                        PermissionSwitchRow(
                                            label = "Allow editing",
                                            checked = allowModify,
                                            onCheckedChange = { allowModify = it },
                                            testTag = "lock_perm_modify"
                                        )
                                    }
                                }
                            }
                        }

                        errorMessage?.let { PdfToolErrorBanner(it) }

                        PdfToolPrimaryButton(
                            label = "Protect PDF",
                            isProcessing = isProcessing,
                            enabled = newPassword.isNotEmpty() && !passwordsMismatch && confirmPassword.isNotEmpty(),
                            testTag = "lock_protect_button",
                            onClick = { runSetPassword(currentSourcePassword) }
                        )
                    } else {
                        OutlinedTextField(
                            value = unlockPassword,
                            onValueChange = {
                                unlockPassword = it
                                unlockInlineError = null
                                errorMessage = null
                            },
                            label = { Text("Current PDF password") },
                            singleLine = true,
                            isError = !unlockInlineError.isNullOrBlank(),
                            supportingText = if (!unlockInlineError.isNullOrBlank()) {
                                {
                                    Text(
                                        text = unlockInlineError.orEmpty(),
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.testTag("unlock_inline_error")
                                    )
                                }
                            } else null,
                            visualTransformation = if (showUnlockPassword) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(
                                    onClick = { showUnlockPassword = !showUnlockPassword },
                                    modifier = Modifier.testTag("unlock_password_toggle")
                                ) {
                                    Icon(
                                        imageVector = if (showUnlockPassword) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = if (showUnlockPassword) "Hide password" else "Show password"
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("unlock_password_input")
                        )

                        errorMessage?.let { PdfToolErrorBanner(it) }

                        PdfToolPrimaryButton(
                            label = "Unlock & Save Copy",
                            isProcessing = isProcessing,
                            enabled = unlockPassword.isNotEmpty(),
                            testTag = "unlock_save_button",
                            onClick = { runRemovePassword() }
                        )
                    }

                    val doneDoc = outputDoc
                    if (doneDoc != null && outputFile != null) {
                        PdfToolSuccessCard(
                            document = doneDoc,
                            summary = outputSummary,
                            onOpenNow = { onOpenDocument(doneDoc) },
                            onSaveToDevice = { saveSafLauncher.launch(doneDoc.displayName) },
                            onShare = { shareBookExternally(context, doneDoc) }
                        )
                    }
                }
            }
        }
    }

    if (showCurrentPasswordDialog) {
        PdfPasswordPromptDialog(
            documentName = displayName,
            title = "Current Password Required",
            confirmLabel = "Continue",
            isUnlocking = isProcessing,
            errorMessage = currentPasswordDialogError,
            onUnlock = { pwd -> runSetPassword(pwd) },
            onCancel = { showCurrentPasswordDialog = false }
        )
    }
}

@Composable
private fun PermissionSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
