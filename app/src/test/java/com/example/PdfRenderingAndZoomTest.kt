package com.example

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.example.data.pdf.computePdfCacheSizeKb
import com.example.ui.components.PdfZoomMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfRenderingAndZoomTest {

    @Test
    fun cacheBudgetUsesOneEighthOfMaxMemoryWithSafeFloor() {
        // 512 MB max heap -> 64 MB = 65536 KB
        val maxMem512Mb = 512L * 1024L * 1024L
        assertEquals(64 * 1024, computePdfCacheSizeKb(maxMem512Mb))

        // Low-RAM device (128 MB max heap) -> 16 MB = 16384 KB
        val maxMem128Mb = 128L * 1024L * 1024L
        assertEquals(16 * 1024, computePdfCacheSizeKb(maxMem128Mb))

        // Very tiny synthetic value -> respects 8 MB floor
        assertEquals(8 * 1024, computePdfCacheSizeKb(16L * 1024L * 1024L))
    }

    @Test
    fun focalZoomPreservesCentroidInPortraitAndLandscape() {
        // Portrait viewport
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
        // Content point originally at portraitCentroid must stay at portraitCentroid on screen
        val pScreenAfter = portraitCentroid * pStep.scale + pStep.offset
        assertEquals(portraitCentroid.x, pScreenAfter.x, 0.01f)
        assertEquals(portraitCentroid.y, pScreenAfter.y, 0.01f)

        // Landscape viewport (rotated!)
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
        // Deeply panned vertically in portrait
        val portraitOffset = Offset(-1000f, -3500f)
        val landscape = IntSize(2200, 1080)
        val clamped = PdfZoomMath.clampOffsetForViewport(
            offset = portraitOffset,
            scale = 2.5f,
            viewportSize = landscape
        )
        val minY = landscape.height - landscape.height * 2.5f // -1620
        assertEquals(-1000f, clamped.x, 0.01f)
        assertEquals(minY, clamped.y, 0.01f)
    }

    @Test
    fun visibleTileSpecAtEightXZoomIsStrictlyBoundedToScreenDimensions() {
        val viewport = IntSize(1080, 2400)
        val zoom = 8f
        val offset = Offset(-3200f, -4100f)

        val spec = PdfZoomMath.computeVisibleTileSpec(
            pageIndex = 3,
            itemTopInLazyColumnPx = 180f,
            pageBaseWidthPx = 1080f,
            pageBaseHeightPx = 1400f,
            zoomScale = zoom,
            offset = offset,
            viewportSize = viewport
        )
        assertNotNull(spec)
        val s = spec!!
        assertEquals(3, s.pageIndex)
        assertTrue(s.tileWidthPx in 1..viewport.width)
        assertTrue(s.tileHeightPx in 1..viewport.height)
        assertEquals(0f, s.screenLeftPx, 0.01f)
        assertEquals(0f, s.screenTopPx, 0.01f)
        assertEquals(3200f, s.cropOffsetXPx, 0.01f)
        // pageScreenTop = 180 * 8 - 4100 = 1440 - 4100 = -2660 -> cropOffsetY = 2660
        assertEquals(2660f, s.cropOffsetYPx, 0.01f)
    }

    @Test
    fun tileSpecReturnsNullWhenBelowThresholdOrOffscreen() {
        val viewport = IntSize(1080, 2400)
        assertNull(
            PdfZoomMath.computeVisibleTileSpec(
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
            PdfZoomMath.computeVisibleTileSpec(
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
