package com.example.ui.components

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.RecentDocument

/**
 * Material 3 bottom sheet allowing users to pick which PDF to open in **Organize** or **Crop Pages**.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectPdfBottomSheet(
    title: String,
    recentPdfs: List<RecentDocument>,
    onBrowseStorage: () -> Unit,
    onSelectPdf: (RecentDocument) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colorScheme = MaterialTheme.colorScheme

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("select_pdf_bottom_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colorScheme.onSurface
            )

            FilledTonalButton(
                onClick = onBrowseStorage,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("select_pdf_browse_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(text = "Browse device storage…")
            }

            HorizontalDivider(color = colorScheme.outlineVariant)

            Text(
                text = "Recent PDFs",
                style = MaterialTheme.typography.labelLarge,
                color = colorScheme.onSurfaceVariant
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp)
                    .testTag("select_pdf_recent_list"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = recentPdfs,
                    key = { it.id }
                ) { pdf ->
                    val sizeLabel = if (pdf.sizeBytes > 0L) {
                        Formatter.formatShortFileSize(context, pdf.sizeBytes)
                    } else {
                        "Local file"
                    }
                    val pagesLabel = if (pdf.pageCount > 0) {
                        "${pdf.pageCount} ${if (pdf.pageCount == 1) "page" else "pages"} • "
                    } else {
                        ""
                    }
                    Surface(
                        onClick = { onSelectPdf(pdf) },
                        shape = MaterialTheme.shapes.large,
                        color = colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("select_pdf_item_${pdf.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DocumentTypeIcon(
                                extension = "pdf",
                                badgeSize = 42.dp,
                                cornerRadius = 12.dp,
                                iconSize = 22.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pdf.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$pagesLabel$sizeLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
