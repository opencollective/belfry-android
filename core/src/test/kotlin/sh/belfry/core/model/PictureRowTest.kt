package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PictureRowTest {
    @Test fun everyPictureHasTheRowsHeightAndItsOwnShape() {
        // four screenshots of a "Website updated" note: 16:9, 9:16, 4:3, unknown
        val b = PictureRow.boxes(listOf(16f / 9f, 9f / 16f, 4f / 3f, null))
        assertEquals(4, b.size, "no +N: every picture has its box")
        for ((_, h) in b) assertEquals(PictureRow.ROW_H, h)
        assertEquals(320f, b[0].first, 0.01f)
        assertEquals(101.25f, b[1].first, 0.01f)
        assertEquals(240f, b[2].first, 0.01f)
        assertEquals(240f, b[3].first, 0.01f, "no dim yet: 4:3 until it loads")
    }

    @Test fun onePictureFitsItsBoxWithoutACut() {
        val wide = PictureRow.boxes(listOf(2f)).single()
        assertEquals(280f to 140f, wide)
        val tall = PictureRow.boxes(listOf(0.5f)).single()
        assertEquals(140f to 280f, tall)
    }

    @Test fun extremeShapesAreBounded() {
        val b = PictureRow.boxes(listOf(20f, 0.01f))
        assertEquals(PictureRow.ROW_H * PictureRow.MAX_RATIO, b[0].first)
        assertEquals(PictureRow.ROW_H * PictureRow.MIN_RATIO, b[1].first)
    }

    @Test fun ratioNeedsBothSides() {
        assertEquals(2f, PictureRow.ratio(200, 100))
        assertNull(PictureRow.ratio(200, null))
        assertNull(PictureRow.ratio(0, 100))
    }
}
