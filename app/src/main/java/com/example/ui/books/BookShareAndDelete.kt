package com.example.ui.books

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.R
import com.example.domain.model.DocumentType
import com.example.domain.model.RecentDocument
import java.io.File

internal fun RecentDocument.cleanBookTitle(): String = displayName
    .replace(Regex("\\.(pdf|epub|docx|doc|rtf|odt|xlsx|xlsb|xls|ods|pptx|ppt)$", RegexOption.IGNORE_CASE), "")
    .replace('_', ' ')
    .trim()
    .ifBlank { displayName }

internal fun DocumentType.toShareMimeType(): String = when (this) {
    DocumentType.PDF -> "application/pdf"
    DocumentType.EPUB -> "application/epub+zip"
    DocumentType.DOC -> "application/msword"
    DocumentType.DOCX -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    DocumentType.RTF -> "application/rtf"
    DocumentType.ODT -> "application/vnd.oasis.opendocument.text"
    DocumentType.XLSX -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    DocumentType.XLS -> "application/vnd.ms-excel"
    DocumentType.XLSB -> "application/vnd.ms-excel.sheet.binary.macroEnabled.12"
    DocumentType.ODS -> "application/vnd.oasis.opendocument.spreadsheet"
    DocumentType.CSV -> "text/csv"
    DocumentType.TSV -> "text/tab-separated-values"
    DocumentType.PPTX -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    DocumentType.PPT -> "application/vnd.ms-powerpoint"
    DocumentType.POTX -> "application/vnd.openxmlformats-officedocument.presentationml.template"
    DocumentType.PPSX -> "application/vnd.openxmlformats-officedocument.presentationml.slideshow"
    DocumentType.MARKDOWN -> "text/markdown"
    DocumentType.HTML -> "text/html"
    DocumentType.TEXT -> "text/plain"
}

/**
 * Shares a book/document externally using Leafpress's FileProvider (`${applicationId}.fileprovider`)
 * with `Intent.ACTION_SEND`, `Intent.FLAG_GRANT_READ_URI_PERMISSION`, and the proper MIME type.
 */
fun shareBookExternally(context: Context, book: RecentDocument): Boolean {
    return runCatching {
        val authority = "${context.packageName}.fileprovider"
        val parsedUri = Uri.parse(book.uriString)
        val localFile = book.localFilePath
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?.takeIf { it.exists() && it.isFile }
            ?: if (parsedUri.scheme == "file" && !parsedUri.path.isNullOrBlank()) {
                File(parsedUri.path!!).takeIf { it.exists() && it.isFile }
            } else {
                null
            }

        val shareUri: Uri = if (localFile != null) {
            FileProvider.getUriForFile(context, authority, localFile)
        } else {
            parsedUri
        }

        val mimeType = book.type.toShareMimeType()
        val subject = book.cleanBookTitle()
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            clipData = ClipData.newRawUri(subject, shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(
            sendIntent,
            context.getString(R.string.action_share)
        ).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
        true
    }.getOrDefault(false)
}

/**
 * Three-dot overflow icon button with Share and Delete actions for every book in Books Sanctuary.
 */
@Composable
fun BookOverflowMenuButton(
    testTagSuffix: String,
    onShare: () -> Unit,
    onRequestDelete: () -> Unit,
    modifier: Modifier = Modifier,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    buttonSize: Dp = 32.dp,
    iconSize: Dp = 20.dp
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier
                .size(buttonSize)
                .testTag("book_more_$testTagSuffix")
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = stringResource(R.string.cd_book_more_options),
                tint = iconTint,
                modifier = Modifier.size(iconSize)
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_share)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null
                    )
                },
                onClick = {
                    expanded = false
                    onShare()
                },
                modifier = Modifier.testTag("book_menu_share_$testTagSuffix")
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                onClick = {
                    expanded = false
                    onRequestDelete()
                },
                modifier = Modifier.testTag("book_menu_delete_$testTagSuffix")
            )
        }
    }
}

/**
 * Material 3 confirmation dialog shown before permanently deleting a book from Leafpress.
 */
@Composable
fun DeleteBookConfirmationDialog(
    book: RecentDocument,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val cleanTitle = book.cleanBookTitle()
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = {
            Text(text = stringResource(R.string.dialog_delete_book_title, cleanTitle))
        },
        text = {
            Text(text = stringResource(R.string.dialog_delete_book_body))
        },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.testTag("confirm_delete_book_button")
            ) {
                Text(stringResource(R.string.action_delete))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_delete_book_button")
            ) {
                Text(stringResource(R.string.dialog_cancel))
            }
        }
    )
}
