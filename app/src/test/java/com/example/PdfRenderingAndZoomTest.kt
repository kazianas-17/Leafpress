package com.example

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.example.data.pdf.computePdfCacheSizeKb
import com.example.ui.components.NormalizedPageRect
import com.example.ui.components.PdfZoomMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfRenderingAndZoomTest {

    @Test
    fun cacheBudgetUsesOneEighthOfMaxMemoryWithSafeFloor() {
        val maxMem512Mb = 512L * 1024L * 1024L
        assertEquals(64 * 1024, computePdfCacheSizeKb(maxMem512Mb))

        val maxMem128Mb = 128L * 1024L * 1024L
        assertEquals(16 * 1024, computePdfCacheSizeKb(maxMem128Mb))

        assertEquals(8 * 1024, computePdfCacheSizeKb(16L * 1024L * 1024L))
    }

    @Test
    fun focalZoomPreservesCentroidInPortraitAndLandscape() {
        val portrait = IntSize(1080, 2200)
        val portraitCentroid = Offset(720f, 1450f)
        val pStep = PdfZoomMath.computeFocalZoomStep(
            currentScale = 1f,
            currentOffset = Offset.Zero,
            centroid = portraitCentroid,
            zoomChange = 2.5f,
            panChange = Offset.Zero,
            viewportSize = portrait
        )
        assertEquals(2.5f, pStep.scale, 0.001f)
        val pScreenAfter = portraitCentroid * pStep.scale + pStep.offset
        assertEquals(portraitCentroid.x, pScreenAfter.x, 0.01f)
        assertEquals(portraitCentroid.y, pScreenAfter.y, 0.01f)

        val landscape = IntSize(2200, 1080)
        val landscapeCentroid = Offset(1640f, 680f)
        val lStep = PdfZoomMath.computeFocalZoomStep(
            currentScale = 1f,
            currentOffset = Offset.Zero,
            centroid = landscapeCentroid,
            zoomChange = 3.0f,
            panChange = Offset.Zero,
            viewportSize = landscape
        )
        assertEquals(3.0f, lStep.scale, 0.001f)
        val lScreenAfter = landscapeCentroid * lStep.scale + lStep.offset
        assertEquals(landscapeCentroid.x, lScreenAfter.x, 0.01f)
        assertEquals(landscapeCentroid.y, lScreenAfter.y, 0.01f)
        assertEquals(0f, lStep.verticalOverflowPx, 0.01f)
    }

    @Test
    fun doubleTapZoomAnchorsTappedPointInLandscapeAndTogglesBackToOneX() {
        val landscape = IntSize(2200, 1080)
        val tapPoint = Offset(1500f, 700f)

        val zoomedIn = PdfZoomMath.computeDoubleTapZoom(
            currentScale = 1f,
            currentOffset = Offset.Zero,
            tapPosition = tapPoint,
            viewportSize = landscape
        )
        assertEquals(PdfZoomMath.DOUBLE_TAP_SCALE, zoomedIn.scale, 0.001f)
        val screenPoint = tapPoint * zoomedIn.scale + zoomedIn.offset
        assertEquals(tapPoint.x, screenPoint.x, 0.01f)
        assertEquals(tapPoint.y, screenPoint.y, 0.01f)

        val zoomedOut = PdfZoomMath.computeDoubleTapZoom(
            currentScale = zoomedIn.scale,
            currentOffset = zoomedIn.offset,
            tapPosition = tapPoint,
            viewportSize = landscape
        )
        assertEquals(1f, zoomedOut.scale, 0.001f)
        assertEquals(Offset.Zero, zoomedOut.offset)
    }

    @Test
    fun rotationReclampsOffsetToNewViewportBounds() {
        val portraitOffset = Offset(-1000f, -3500f)
        val landscape = IntSize(2200, 1080)
        val clamped = PdfZoomMath.clampOffsetForViewport(
            offset = portraitOffset,
            scale = 2.5f,
            viewportSize = landscape
        )
        val minY = landscape.height - landscape.height * 2.5f
        assertEquals(-1000f, clamped.x, 0.01f)
        assertEquals(minY, clamped.y, 0.01f)
    }

    @Test
    fun overscanTileSpecAt800PercentZoomIncludesBufferAndCapsAt2048px() {
        val viewport = IntSize(1080, 1920)
        val zoom = 8f
        val offset = Offset(-3600f, -4200f)

        val visible = PdfZoomMath.computeVisiblePageRect(
            itemTopInLazyColumnPx = 120f,
            pageBaseWidthPx = 1080f,
            pageBaseHeightPx = 1400f,
            zoomScale = zoom,
            offset = offset,
            viewportSize = viewport
        )
        assertNotNull(visible)

        val spec = PdfZoomMath.computeOverscanTileSpec(
            pageIndex = 3,
            itemTopInLazyColumnPx = 120f,
            pageBaseWidthPx = 1080f,
            pageBaseHeightPx = 1400f,
            zoomScale = zoom,
            offset = offset,
            viewportSize = viewport
        )
        assertNotNull(spec)
        val s = spec!!
        assertEquals(3, s.pageIndex)
        assertEquals(8f, s.tileScale, 0.001f)

        // Longest side strictly capped at 2048px while maintaining high resolution
        assertTrue(s.bitmapWidthPx in 2..PdfZoomMath.MAX_TILE_DIMENSION_PX)
        assertTrue(s.bitmapHeightPx in 2..PdfZoomMath.MAX_TILE_DIMENSION_PX)
        assertTrue(s.bitmapWidthPx >= 900)
        assertTrue(s.bitmapHeightPx >= 1500)

        // Buffered normalized rect must strictly surround the visible rect (clamped to [0..1])
        val vis = visible!!
        assertTrue(s.tilePageRect.left < vis.left)
        assertTrue(s.tilePageRect.top < vis.top)
        assertTrue(s.tilePageRect.right > vis.right)
        assertTrue(s.tilePageRect.bottom > vis.bottom)
        assertTrue(s.tilePageRect.left >= 0f && s.tilePageRect.right <= 1f)
        assertTrue(s.tilePageRect.top >= 0f && s.tilePageRect.bottom <= 1f)
    }

    @Test
    fun smallPanAndMinorScaleChangeInsideOverscanTriggersZeroRerenders() {
        val viewport = IntSize(720, 1280)
        val initialZoom = 4.0f
        val initialOffset = Offset(-1080f, -1500f)

        val spec = PdfZoomMath.computeOverscanTileSpec(
            pageIndex = 0,
            itemTopInLazyColumnPx = 0f,
            pageBaseWidthPx = 720f,
            pageBaseHeightPx = 1000f,
            zoomScale = initialZoom,
            offset = initialOffset,
            viewportSize = viewport
        )!!

        // Slight touch / 40px pan inside overscan buffer -> NO re-render
        val afterSmallPan = PdfZoomMath.computeVisiblePageRect(
            itemTopInLazyColumnPx = 0f,
            pageBaseWidthPx = 720f,
            pageBaseHeightPx = 1000f,
            zoomScale = initialZoom,
            offset = Offset(-1120f, -1540f),
            viewportSize = viewport
        )!!
        assertFalse(
            PdfZoomMath.shouldRerenderTile(
                existingTileRect = spec.tilePageRect,
                existingTileScale = spec.tileScale,
                visiblePageRect = afterSmallPan,
                currentScale = initialZoom
            )
        )

        // Small zoom delta (8% <= 12%) inside overscan -> NO re-render
        assertFalse(
            PdfZoomMath.shouldRerenderTile(
                existingTileRect = spec.tilePageRect,
                existingTileScale = spec.tileScale,
                visiblePageRect = afterSmallPan,
                currentScale = initialZoom * 1.08f
            )
        )

        // Larger zoom delta (15% > 12%) -> MUST trigger re-render
        assertTrue(
            PdfZoomMath.shouldRerenderTile(
                existingTileRect = spec.tilePageRect,
                existingTileScale = spec.tileScale,
                visiblePageRect = afterSmallPan,
                currentScale = initialZoom * 1.15f
            )
        )

        // Pan far outside buffered overscan rect -> MUST trigger re-render
        val afterLargePan = PdfZoomMath.computeVisiblePageRect(
            itemTopInLazyColumnPx = 0f,
            pageBaseWidthPx = 720f,
            pageBaseHeightPx = 1000f,
            zoomScale = initialZoom,
            offset = Offset(-1800f, -1500f),
            viewportSize = viewport
        )!!
        assertTrue(
            PdfZoomMath.shouldRerenderTile(
                existingTileRect = spec.tilePageRect,
                existingTileScale = spec.tileScale,
                visiblePageRect = afterLargePan,
                currentScale = initialZoom
            )
        )
    }

    @Test
    fun restingAtPageBoundaryDoesNotTriggerSpuriousRerender() {
        val viewport = IntSize(720, 1280)
        val zoom = 3.0f
        // Resting at top-left corner of page (offset = 0,0)
        val spec = PdfZoomMath.computeOverscanTileSpec(
            pageIndex = 0,
            itemTopInLazyColumnPx = 0f,
            pageBaseWidthPx = 720f,
            pageBaseHeightPx = 1000f,
            zoomScale = zoom,
            offset = Offset.Zero,
            viewportSize = viewport
        )!!
        assertEquals(0f, spec.tilePageRect.left, 0.0001f)
        assertEquals(0f, spec.tilePageRect.top, 0.0001f)

        val visible = PdfZoomMath.computeVisiblePageRect(
            itemTopInLazyColumnPx = 0f,
            pageBaseWidthPx = 720f,
            pageBaseHeightPx = 1000f,
            zoomScale = zoom,
            offset = Offset.Zero,
            viewportSize = viewport
        )!!
        assertFalse(
            PdfZoomMath.shouldRerenderTile(
                existingTileRect = spec.tilePageRect,
                existingTileScale = spec.tileScale,
                visiblePageRect = visible,
                currentScale = zoom
            )
        )
    }

    @Test
    fun projectTileToScreenTracksLivePanAndZoomExactly() {
        val tileRect = NormalizedPageRect(0.25f, 0.20f, 0.75f, 0.60f)
        val projected = PdfZoomMath.projectTileToScreen(
            tilePageRect = tileRect,
            itemTopInLazyColumnPx = 100f,
            pageBaseWidthPx = 1000f,
            pageBaseHeightPx = 1500f,
            zoomScale = 4f,
            offset = Offset(-500f, -800f)
        )
        // scaledPageW = 4000, scaledPageH = 6000
        // pageScreenLeft = -500, pageScreenTop = 100 * 4 - 800 = -400
        assertEquals(-500f + 0.25f * 4000f, projected.dstLeftPx, 0.01f)
        assertEquals(-400f + 0.20f * 6000f, projected.dstTopPx, 0.01f)
        assertEquals(0.50f * 4000f, projected.dstWidthPx, 0.01f)
        assertEquals(0.40f * 6000f, projected.dstHeightPx, 0.01f)
    }

    @Test
    fun tileSpecReturnsNullWhenBelowThresholdOrOffscreen() {
        val viewport = IntSize(1080, 2400)
        assertNull(
            PdfZoomMath.computeOverscanTileSpec(
                pageIndex = 0,
                itemTopInLazyColumnPx = 0f,
                pageBaseWidthPx = 1080f,
                pageBaseHeightPx = 1400f,
                zoomScale = 1.10f,
                offset = Offset.Zero,
                viewportSize = viewport
            )
        )
        assertNull(
            PdfZoomMath.computeOverscanTileSpec(
                pageIndex = 5,
                itemTopInLazyColumnPx = 2000f,
                pageBaseWidthPx = 1080f,
                pageBaseHeightPx = 1400f,
                zoomScale = 3f,
                offset = Offset.Zero,
                viewportSize = viewport
            )
        )
    }
}
