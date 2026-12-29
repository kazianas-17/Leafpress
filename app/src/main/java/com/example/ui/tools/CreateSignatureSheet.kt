package com.example.ui.tools

import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.UUID

/**
 * Picker sheet listing saved offline signatures & initials with Draw New / Type New actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignaturePickerBottomSheet(
    signatures: List<SavedSignature>,
    onSelectSignature: (SavedSignature) -> Unit,
    onDeleteSignature: (String) -> Unit,
    onOpenCreate: (initialTab: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colorScheme = MaterialTheme.colorScheme

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("signature_picker_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Signatures & Initials",
                style = MaterialTheme.typography.titleLarge,
                color = colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { onOpenCreate(0) },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("signature_draw_new_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Draw,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Draw New")
                }
                OutlinedButton(
                    onClick = { onOpenCreate(1) },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("signature_type_new_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Title,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Type New")
                }
            }

            HorizontalDivider(color = colorScheme.outlineVariant)

            if (signatures.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No saved signatures yet. Draw or type one to reuse anytime.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(signatures, key = { it.id }) { sig ->
                        Surface(
                            onClick = { onSelectSignature(sig) },
                            shape = RoundedCornerShape(14.dp),
                            color = colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("saved_signature_item_${sig.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(54.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    SignaturePreviewCanvas(
                                        signature = sig,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = sig.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colorScheme.onSurfaceVariant
                                    )
                                    IconButton(
                                        onClick = { onDeleteSignature(sig.id) },
                                        modifier = Modifier.testTag("delete_signature_${sig.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Delete ${sig.label}",
                                            tint = colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Modal sheet for creating a reusable drawn (Bezier smoothed) or typed (italic serif) signature.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateSignatureSheet(
    initialTab: Int = 0,
    onConfirm: (signature: SavedSignature, saveForReuse: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colorScheme = MaterialTheme.colorScheme

    var activeTab by remember { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    var selectedLabel by remember { mutableStateOf("Signature") }
    var selectedColorHex by remember { mutableStateOf("#111827") }
    var strokeWidthPt by remember { mutableFloatStateOf(2.5f) }
    var saveForReuse by remember { mutableStateOf(true) }

    // Draw tab state
    val committedStrokes = remember { mutableStateListOf<List<Offset>>() }
    var activeStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }

    // Type tab state
    var typedName by remember { mutableStateOf("") }

    val activeColor = remember(selectedColorHex) { hexToComposeColor(selectedColorHex) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("create_signature_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Create $selectedLabel",
                    style = MaterialTheme.typography.titleLarge
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = selectedLabel == "Signature",
                        onClick = { selectedLabel = "Signature" },
                        label = { Text("Signature") },
                        modifier = Modifier.testTag("sig_label_signature")
                    )
                    FilterChip(
                        selected = selectedLabel == "Initials",
                        onClick = { selectedLabel = "Initials" },
                        label = { Text("Initials") },
                        modifier = Modifier.testTag("sig_label_initials")
                    )
                }
            }

            PrimaryTabRow(selectedTabIndex = activeTab) {
                Tab(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    text = { Text("Draw") },
                    modifier = Modifier.testTag("sig_tab_draw")
                )
                Tab(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    text = { Text("Type") },
                    modifier = Modifier.testTag("sig_tab_type")
                )
            }

            // Ink color swatches
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Ink",
                    style = MaterialTheme.typography.labelLarge,
                    color = colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 4.dp)
                )
                SIGNATURE_INK_SWATCHES.forEach { swatch ->
                    val selected = selectedColorHex.equals(swatch.hex, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.RadioButton) { selectedColorHex = swatch.hex }
                            .semantics { contentDescription = "${swatch.label} ink" },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (selected) 30.dp else 24.dp)
                                .clip(CircleShape)
                                .background(Color(swatch.colorArgb))
                                .border(
                                    width = if (selected) 3.dp else 1.dp,
                                    color = if (selected) colorScheme.primary else colorScheme.outlineVariant,
                                    shape = CircleShape
                                )
                        )
                    }
                }
            }

            if (activeTab == 0) {
                // Stroke width selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Stroke",
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onSurfaceVariant
                    )
                    listOf(1.5f to "Thin", 2.5f to "Medium", 4.0f to "Bold").forEach { (w, label) ->
                        FilterChip(
                            selected = strokeWidthPt == w,
                            onClick = { strokeWidthPt = w },
                            label = { Text(label) },
                            modifier = Modifier.testTag("sig_width_${label.lowercase()}")
                        )
                    }
                }

                // Drawing pad
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.White,
                    border = BorderStroke(1.5.dp, colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .testTag("sig_draw_pad")
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    detectTapGestures { offset ->
                                        committedStrokes.add(listOf(offset, offset + Offset(0.5f, 0.5f)))
                                    }
                                }
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { start ->
                                            activeStroke = listOf(start)
                                        },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            activeStroke = activeStroke + change.position
                                        },
                                        onDragEnd = {
                                            if (activeStroke.isNotEmpty()) {
                                                committedStrokes.add(activeStroke)
                                                activeStroke = emptyList()
                                            }
                                        },
                                        onDragCancel = {
                                            activeStroke = emptyList()
                                        }
                                    )
                                }
                        ) {
                            // Subtle baseline rule
                            val baseY = size.height * 0.78f
                            drawLine(
                                color = Color(0xFFDCE2DE),
                                start = Offset(24.dp.toPx(), baseY),
                                end = Offset(size.width - 24.dp.toPx(), baseY),
                                strokeWidth = 1.dp.toPx()
                            )

                            val strokePx = strokeWidthPt * 1.45.dp.toPx()
                            val strokeStyle = Stroke(
                                width = strokePx,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                            val allStrokes = if (activeStroke.isEmpty()) committedStrokes else committedStrokes + listOf(activeStroke)
                            for (pts in allStrokes) {
                                if (pts.isEmpty()) continue
                                val path = androidx.compose.ui.graphics.Path()
                                path.moveTo(pts[0].x, pts[0].y)
                                if (pts.size == 1) {
                                    path.lineTo(pts[0].x + 0.5f, pts[0].y + 0.5f)
                                } else {
                                    for (i in 1 until pts.size) {
                                        val prev = pts[i - 1]
                                        val curr = pts[i]
                                        val midX = (prev.x + curr.x) * 0.5f
                                        val midY = (prev.y + curr.y) * 0.5f
                                        path.quadraticTo(prev.x, prev.y, midX, midY)
                                    }
                                    path.lineTo(pts.last().x, pts.last().y)
                                }
                                drawPath(path = path, color = activeColor, style = strokeStyle)
                            }
                        }

                        if (committedStrokes.isEmpty() && activeStroke.isEmpty()) {
                            Text(
                                text = "Sign here with your finger",
                                style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                                color = Color(0xFF9CA3AF),
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(
                        onClick = {
                            if (committedStrokes.isNotEmpty()) {
                                committedStrokes.removeAt(committedStrokes.lastIndex)
                            }
                        },
                        enabled = committedStrokes.isNotEmpty(),
                        modifier = Modifier.testTag("sig_undo_stroke")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Undo,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Undo")
                    }
                    TextButton(
                        onClick = {
                            committedStrokes.clear()
                            activeStroke = emptyList()
                        },
                        enabled = committedStrokes.isNotEmpty(),
                        modifier = Modifier.testTag("sig_clear_pad")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Clear,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
            } else {
                OutlinedTextField(
                    value = typedName,
                    onValueChange = { typedName = it },
                    label = { Text("Full name or initials") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sig_type_input")
                )

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.White,
                    border = BorderStroke(1.5.dp, colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (typedName.isBlank()) {
                            Text(
                                text = "Preview appears here",
                                style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                                color = Color(0xFF9CA3AF)
                            )
                        } else {
                            SignaturePreviewCanvas(
                                signature = SavedSignature(
                                    label = selectedLabel,
                                    isTyped = true,
                                    typedText = typedName.trim(),
                                    colorHex = selectedColorHex,
                                    aspectRatio = measureTypedSignatureAspectRatio(typedName)
                                ),
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Save for reuse",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colorScheme.onSurface
                )
                Switch(
                    checked = saveForReuse,
                    onCheckedChange = { saveForReuse = it },
                    modifier = Modifier.testTag("sig_save_reuse_switch")
                )
            }

            val canSubmit = if (activeTab == 0) committedStrokes.isNotEmpty() else typedName.trim().isNotEmpty()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        val sig = if (activeTab == 0) {
                            val (normalized, aspect) = SignatureStore.normalizeDrawingStrokes(committedStrokes.toList())
                            SavedSignature(
                                id = UUID.randomUUID().toString(),
                                label = selectedLabel,
                                isTyped = false,
                                colorHex = selectedColorHex,
                                strokeWidthPt = strokeWidthPt,
                                aspectRatio = aspect,
                                strokes = normalized
                            )
                        } else {
                            val clean = typedName.trim()
                            SavedSignature(
                                id = UUID.randomUUID().toString(),
                                label = selectedLabel,
                                isTyped = true,
                                typedText = clean,
                                colorHex = selectedColorHex,
                                aspectRatio = measureTypedSignatureAspectRatio(clean)
                            )
                        }
                        onConfirm(sig, saveForReuse)
                    },
                    enabled = canSubmit,
                    modifier = Modifier
                        .weight(1.4f)
                        .height(48.dp)
                        .testTag("sig_use_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Use $selectedLabel", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * Renders either a drawn vector Bezier signature or a typed italic serif signature inside any box.
 */
@Composable
fun SignaturePreviewCanvas(
    signature: SavedSignature,
    modifier: Modifier = Modifier
) {
    val inkColor = remember(signature.colorHex) { hexToComposeColor(signature.colorHex) }
    val androidColor = remember(signature.colorHex) { parseColorHexSafe(signature.colorHex) }
    val italicSerif = remember { Typeface.create(Typeface.SERIF, Typeface.ITALIC) }

    Canvas(modifier = modifier) {
        if (signature.isTyped) {
            val text = signature.typedText.trim().ifEmpty { return@Canvas }
            val paint = android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.SUBPIXEL_TEXT_FLAG
            ).apply {
                typeface = italicSerif
                this.color = androidColor
                textSize = (size.height * 0.62f).coerceIn(10f, 160f)
            }
            val measured = paint.measureText(text)
            val maxW = size.width * 0.94f
            if (measured > maxW && measured > 0f) {
                paint.textSize *= (maxW / measured)
            }
            val fm = paint.fontMetrics
            val drawX = (size.width - paint.measureText(text)) * 0.5f
            val drawY = (size.height - (fm.descent - fm.ascent)) * 0.5f - fm.ascent
            drawContext.canvas.nativeCanvas.drawText(text, drawX, drawY, paint)
        } else {
            val strokePx = (signature.strokeWidthPt * (size.height / 52f).coerceIn(0.6f, 3f)).dp.toPx() * 0.45f
            val style = Stroke(
                width = strokePx.coerceIn(1.5f, 12f),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
            for (pts in signature.strokes) {
                val path = buildSmoothStrokePath(
                    points = pts,
                    widthPx = size.width,
                    heightPx = size.height
                )
                drawPath(path = path, color = inkColor, style = style)
            }
        }
    }
}
