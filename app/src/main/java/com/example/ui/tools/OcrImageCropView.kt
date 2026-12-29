package com.example.ui.tools

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private const val MIN_CROP_FRAC = 0.08f

/**
 * Interactive image preview with live rotation and a draggable normalized (`0f..1f`) crop overlay
 * featuring accessible 48.dp corner handles.
 */
@Composable
fun OcrImageCropView(
    bitmap: Bitmap,
    rotationDegrees: Int,
    cropRect: NormalizedCropRect,
    onCropRectChange: (NormalizedCropRect) -> Unit,
    modifier: Modifier = Modifier
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val density = LocalDensity.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val currentCrop by rememberUpdatedState(cropRect)

    val normRot = ((rotationDegrees % 360) + 360) % 360
    val displayAspect = remember(bitmap, normRot) {
        val w = bitmap.width.coerceAtLeast(1).toFloat()
        val h = bitmap.height.coerceAtLeast(1).toFloat()
        if (normRot == 90 || normRot == 270) h / w else w / h
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .testTag("ocr_image_crop_preview")
    ) {
        val viewW = with(density) { maxWidth.toPx() }
        val viewH = with(density) { maxHeight.toPx() }
        val marginPx = with(density) { 12.dp.toPx() }
        val (imgLeft, imgTop, imgSize) = remember(viewW, viewH, displayAspect, marginPx) {
            computeFittedPageRect(viewW, viewH, displayAspect, marginPx)
        }
        val imgW = imgSize.first
        val imgH = imgSize.second

        // Draw upright bitmap centered inside fitted box
        Box(
            modifier = Modifier
                .offset { IntOffset(imgLeft.roundToInt(), imgTop.roundToInt()) }
                .size(
                    width = with(density) { imgW.toDp() },
                    height = with(density) { imgH.toDp() }
                ),
            contentAlignment = Alignment.Center
        ) {
            val rawW = if (normRot == 90 || normRot == 270) imgH else imgW
            val rawH = if (normRot == 90 || normRot == 270) imgW else imgH
            Image(
                bitmap = imageBitmap,
                contentDescription = "Selected image preview for OCR",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .size(
                        width = with(density) { rawW.toDp() },
                        height = with(density) { rawH.toDp() }
                    )
                    .graphicsLayer { rotationZ = normRot.toFloat() }
            )
        }

        // Translucent scrim + crisp border + rule-of-thirds guides
        Canvas(
            modifier = Modifier
                .offset { IntOffset(imgLeft.roundToInt(), imgTop.roundToInt()) }
                .size(
                    width = with(density) { imgW.toDp() },
                    height = with(density) { imgH.toDp() }
                )
        ) {
            val cl = cropRect.left * size.width
            val ct = cropRect.top * size.height
            val cr = cropRect.right * size.width
            val cb = cropRect.bottom * size.height
            val cw = (cr - cl).coerceAtLeast(1f)
            val ch = (cb - ct).coerceAtLeast(1f)

            val scrim = Color.Black.copy(alpha = 0.45f)
            if (ct > 0f) {
                drawRect(scrim, topLeft = Offset.Zero, size = Size(size.width, ct))
            }
            if (cb < size.height) {
                drawRect(scrim, topLeft = Offset(0f, cb), size = Size(size.width, size.height - cb))
            }
            if (cl > 0f) {
                drawRect(scrim, topLeft = Offset(0f, ct), size = Size(cl, ch))
            }
            if (cr < size.width) {
                drawRect(scrim, topLeft = Offset(cr, ct), size = Size(size.width - cr, ch))
            }

            // Subtle rule-of-thirds lines
            val guideColor = Color.White.copy(alpha = 0.35f)
            val guideStroke = 1.dp.toPx()
            for (i in 1..2) {
                val gx = cl + cw * (i / 3f)
                val gy = ct + ch * (i / 3f)
                drawLine(guideColor, Offset(gx, ct), Offset(gx, cb), strokeWidth = guideStroke)
                drawLine(guideColor, Offset(cl, gy), Offset(cr, gy), strokeWidth = guideStroke)
            }

            // Crop frame border
            drawRect(
                color = primaryColor,
                topLeft = Offset(cl, ct),
                size = Size(cw, ch),
                style = Stroke(width = 2.dp.toPx())
            )
        }

        // Move interior drag area
        val cropLeftPx = imgLeft + cropRect.left * imgW
        val cropTopPx = imgTop + cropRect.top * imgH
        val cropWidthPx = ((cropRect.right - cropRect.left) * imgW).coerceAtLeast(1f)
        val cropHeightPx = ((cropRect.bottom - cropRect.top) * imgH).coerceAtLeast(1f)

        Box(
            modifier = Modifier
                .offset { IntOffset(cropLeftPx.roundToInt(), cropTopPx.roundToInt()) }
                .size(
                    width = with(density) { cropWidthPx.toDp() },
                    height = with(density) { cropHeightPx.toDp() }
                )
                .pointerInput(imgW, imgH) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        val c = currentCrop
                        val dx = drag.x / imgW.coerceAtLeast(1f)
                        val dy = drag.y / imgH.coerceAtLeast(1f)
                        val w = c.right - c.left
                        val h = c.bottom - c.top
                        val newL = (c.left + dx).coerceIn(0f, (1f - w).coerceAtLeast(0f))
                        val newT = (c.top + dy).coerceIn(0f, (1f - h).coerceAtLeast(0f))
                        onCropRectChange(NormalizedCropRect(newL, newT, newL + w, newT + h))
                    }
                }
        )

        // Accessible 48.dp corner handles
        val handleSizePx = with(density) { 48.dp.toPx() }
        val halfHandle = handleSizePx * 0.5f

        CropCornerHandle(
            centerX = cropLeftPx,
            centerY = cropTopPx,
            halfHandlePx = halfHandle,
            description = "Resize top-left crop corner",
            borderColor = primaryColor,
            testTag = "ocr_crop_handle_tl",
            onDrag = { dxPx, dyPx ->
                val c = currentCrop
                val nl = (c.left + dxPx / imgW.coerceAtLeast(1f)).coerceIn(0f, c.right - MIN_CROP_FRAC)
                val nt = (c.top + dyPx / imgH.coerceAtLeast(1f)).coerceIn(0f, c.bottom - MIN_CROP_FRAC)
                onCropRectChange(c.copy(left = nl, top = nt))
            }
        )
        CropCornerHandle(
            centerX = cropLeftPx + cropWidthPx,
            centerY = cropTopPx,
            halfHandlePx = halfHandle,
            description = "Resize top-right crop corner",
            borderColor = primaryColor,
            testTag = "ocr_crop_handle_tr",
            onDrag = { dxPx, dyPx ->
                val c = currentCrop
                val nr = (c.right + dxPx / imgW.coerceAtLeast(1f)).coerceIn(c.left + MIN_CROP_FRAC, 1f)
                val nt = (c.top + dyPx / imgH.coerceAtLeast(1f)).coerceIn(0f, c.bottom - MIN_CROP_FRAC)
                onCropRectChange(c.copy(right = nr, top = nt))
            }
        )
        CropCornerHandle(
            centerX = cropLeftPx,
            centerY = cropTopPx + cropHeightPx,
            halfHandlePx = halfHandle,
            description = "Resize bottom-left crop corner",
            borderColor = primaryColor,
            testTag = "ocr_crop_handle_bl",
            onDrag = { dxPx, dyPx ->
                val c = currentCrop
                val nl = (c.left + dxPx / imgW.coerceAtLeast(1f)).coerceIn(0f, c.right - MIN_CROP_FRAC)
                val nb = (c.bottom + dyPx / imgH.coerceAtLeast(1f)).coerceIn(c.top + MIN_CROP_FRAC, 1f)
                onCropRectChange(c.copy(left = nl, bottom = nb))
            }
        )
        CropCornerHandle(
            centerX = cropLeftPx + cropWidthPx,
            centerY = cropTopPx + cropHeightPx,
            halfHandlePx = halfHandle,
            description = "Resize bottom-right crop corner",
            borderColor = primaryColor,
            testTag = "ocr_crop_handle_br",
            onDrag = { dxPx, dyPx ->
                val c = currentCrop
                val nr = (c.right + dxPx / imgW.coerceAtLeast(1f)).coerceIn(c.left + MIN_CROP_FRAC, 1f)
                val nb = (c.bottom + dyPx / imgH.coerceAtLeast(1f)).coerceIn(c.top + MIN_CROP_FRAC, 1f)
                onCropRectChange(c.copy(right = nr, bottom = nb))
            }
        )
    }
}

@Composable
private fun CropCornerHandle(
    centerX: Float,
    centerY: Float,
    halfHandlePx: Float,
    description: String,
    borderColor: Color,
    testTag: String,
    onDrag: (Float, Float) -> Unit
) {
    val latestOnDrag by rememberUpdatedState(onDrag)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .offset {
                IntOffset(
                    (centerX - halfHandlePx).roundToInt(),
                    (centerY - halfHandlePx).roundToInt()
                )
            }
            .size(48.dp)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                detectDragGestures { change, drag ->
                    change.consume()
                    latestOnDrag(drag.x, drag.y)
                }
            }
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(Color.White)
                .border(2.5.dp, borderColor, CircleShape)
        )
    }
}
