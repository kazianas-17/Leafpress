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
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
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

/**
 * Dedicated Tools tab hosting the full expressive bento grid for Merge, Split, Organize,
 * Crop, Combine to PDF, and Open DOCX.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsHubScreen(
    onOpenMerge: () -> Unit,
    onOpenSplit: () -> Unit,
    onOpenOrganize: () -> Unit,
    onOpenCrop: () -> Unit,
    onOpenCombine: () -> Unit,
    onOpenCompress: () -> Unit = {},
    onOpenDocx: () -> Unit,
    onOpenSpreadsheet: () -> Unit = {},
    onOpenPresentation: () -> Unit = {},
    modifier: Modifier = Modifier
) {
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
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    text = "All tools run 100% locally on your device.",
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
                        title = stringResource(R.string.action_merge),
                        subtitle = stringResource(R.string.action_merge_sub),
                        icon = Icons.Filled.MergeType,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = onOpenMerge,
                        modifier = Modifier
                            .weight(1.15f)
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
                            .weight(0.85f)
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
                            .weight(0.9f)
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
                            .weight(1.1f)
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
                            .weight(1.05f)
                            .testTag("tools_bento_combine")
                    )
                    ToolsBentoCard(
                        title = stringResource(R.string.action_open_docx),
                        subtitle = stringResource(R.string.action_open_docx_sub),
                        icon = Icons.Filled.Article,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        onClick = onOpenDocx,
                        modifier = Modifier
                            .weight(0.95f)
                            .testTag("tools_bento_docx")
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ToolsBentoCard(
                        title = "Compress",
                        subtitle = "Shrink PDF size",
                        icon = Icons.Filled.Compress,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        onClick = onOpenCompress,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_compress")
                    )
                    ToolsBentoCard(
                        title = "Sheets",
                        subtitle = "XLSX, XLS, ODS",
                        icon = Icons.Filled.GridOn,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = onOpenSpreadsheet,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_sheets")
                    )
                    ToolsBentoCard(
                        title = "Slides",
                        subtitle = "PPTX decks",
                        icon = Icons.Filled.Slideshow,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        onClick = onOpenPresentation,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_bento_slides")
                    )
                }
            }
        }
    }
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
            .height(126.dp)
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
