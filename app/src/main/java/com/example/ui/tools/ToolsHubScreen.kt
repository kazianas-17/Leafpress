package com.example.ui.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.filled.BrandingWatermark
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.AboutLeafpressSheet
import com.example.ui.components.LeafpressAboutFooter

/**
 * Dedicated Tools tab focused cleanly on offline PDF utilities in a balanced 2-column bento grid:
 * Merge PDFs, Split PDF, Organize, Crop Pages, Combine to PDF, and Compress PDF.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsHubScreen(
    onOpenMerge: () -> Unit,
    onOpenSplit: () -> Unit,
    onOpenOrganize: () -> Unit,
    onOpenCrop: () -> Unit,
    onOpenCombine: () -> Unit,
    onOpenCompress: () -> Unit,
    onOpenNUp: () -> Unit = {},
    onOpenWatermark: () -> Unit = {},
    onOpenPageNumbers: () -> Unit = {},
    onOpenLockUnlock: () -> Unit = {},
    onOpenFillAndSign: () -> Unit = {},
    onOpenRedactPdf: () -> Unit = {},
    onOpenOcrExtract: () -> Unit = {},
    onOpenSearchablePdf: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showAboutSheet by rememberSaveable { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    text = "Tools",
                    style = MaterialTheme.typography.headlineMedium
                )
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            windowInsets = WindowInsets(0, 0, 0, 0)
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .align(Alignment.CenterHorizontally)
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    text = "All PDF tools run 100% locally on your device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ToolsBentoCard(
                        title = stringResource(R.string.action_ocr_extract),
                        subtitle = stringResource(R.string.action_ocr_extract_sub),
                        icon = Icons.Filled.DocumentScanner,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = onOpenOcrExtract,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_ocr_extract")
                    )
                    ToolsBentoCard(
                        title = stringResource(R.string.action_searchable_pdf),
                        subtitle = stringResource(R.string.action_searchable_pdf_sub),
                        icon = Icons.Rounded.FindInPage,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = onOpenSearchablePdf,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_searchable_pdf")
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ToolsBentoCard(
                        title = stringResource(R.string.action_fill_sign),
                        subtitle = stringResource(R.string.action_fill_sign_sub),
                        icon = Icons.Filled.Draw,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = onOpenFillAndSign,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_fill_sign")
                    )
                    ToolsBentoCard(
                        title = stringResource(R.string.action_redact_pdf),
                        subtitle = stringResource(R.string.action_redact_pdf_sub),
                        icon = Icons.Filled.Security,
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        onClick = onOpenRedactPdf,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_redact_pdf")
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ToolsBentoCard(
                        title = stringResource(R.string.action_merge),
                        subtitle = stringResource(R.string.action_merge_sub),
                        icon = Icons.Filled.MergeType,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = onOpenMerge,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_merge")
                    )
                    ToolsBentoCard(
                        title = stringResource(R.string.action_split),
                        subtitle = stringResource(R.string.action_split_sub),
                        icon = Icons.AutoMirrored.Filled.CallSplit,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = onOpenSplit,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_split")
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ToolsBentoCard(
                        title = stringResource(R.string.action_organize),
                        subtitle = stringResource(R.string.action_organize_sub),
                        icon = Icons.Filled.GridView,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        onClick = onOpenOrganize,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_organize")
                    )
                    ToolsBentoCard(
                        title = stringResource(R.string.action_crop),
                        subtitle = stringResource(R.string.action_crop_sub),
                        icon = Icons.Filled.Crop,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        onClick = onOpenCrop,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_crop")
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ToolsBentoCard(
                        title = stringResource(R.string.action_combine),
                        subtitle = stringResource(R.string.action_combine_sub),
                        icon = Icons.Filled.Collections,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        onClick = onOpenCombine,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_combine")
                    )
                    ToolsBentoCard(
                        title = stringResource(R.string.action_compress),
                        subtitle = stringResource(R.string.action_compress_sub),
                        icon = Icons.Filled.Compress,
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = onOpenCompress,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_compress")
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ToolsBentoCard(
                        title = stringResource(R.string.action_nup),
                        subtitle = stringResource(R.string.action_nup_sub),
                        icon = Icons.Filled.Dashboard,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.9f),
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = onOpenNUp,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_nup")
                    )
                    ToolsBentoCard(
                        title = stringResource(R.string.action_watermark),
                        subtitle = stringResource(R.string.action_watermark_sub),
                        icon = Icons.Filled.BrandingWatermark,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        onClick = onOpenWatermark,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_watermark")
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ToolsBentoCard(
                        title = stringResource(R.string.action_page_numbers),
                        subtitle = stringResource(R.string.action_page_numbers_sub),
                        icon = Icons.Filled.FormatListNumbered,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        onClick = onOpenPageNumbers,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_page_numbers")
                    )
                    ToolsBentoCard(
                        title = stringResource(R.string.action_lock_unlock),
                        subtitle = stringResource(R.string.action_lock_unlock_sub),
                        icon = Icons.Filled.Lock,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.92f),
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        onClick = onOpenLockUnlock,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_lock_unlock")
                    )
                }
            }

            item(key = "tools_about_footer") {
                LeafpressAboutFooter(
                    onClick = { showAboutSheet = true },
                    tag = "tools_about_footer",
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }

    AboutLeafpressSheet(
        visible = showAboutSheet,
        onDismiss = { showAboutSheet = false }
    )
}

@Composable
private fun ToolsBentoCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .height(132.dp)
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(contentColor.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
