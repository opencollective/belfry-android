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
        assertEquals(140f * 16 / 9, b[0].first, 0.01f)
        assertEquals(78.75f, b[1].first, 0.01f)
        assertEquals(140f * 4 / 3, b[2].first, 0.01f)
        assertEquals(140f * 4 / 3, b[3].first, 0.01f, "no dim yet: 4:3 until it loads")
        val dm = PictureRow.boxes(listOf(2f, 1f), PictureRow.ROW_H_DM)
        assertEquals(300f to 150f, dm[0])
        assertEquals(150f to 150f, dm[1])
    }

    @Test fun onePictureFitsItsBoxWithoutACut() {
        val wide = PictureRow.boxes(listOf(2f)).single()
        assertEquals(250f to 125f, wide)
        val tall = PictureRow.boxes(listOf(0.5f)).single()
        assertEquals(125f to 250f, tall)
    }

    @Test fun extremeShapesAreBounded() {
        val b = PictureRow.boxes(listOf(20f, 0.01f))
        assertEquals(PictureRow.ROW_H * PictureRow.MAX_RATIO, b[0].first)
        assertEquals(PictureRow.ROW_H * PictureRow.MIN_RATIO, b[1].first)
    }

    @Test fun screenReadersHearWhereTheyAre() {
        assertEquals("Picture 2 of 6", PictureRow.label(1, 6))
        assertEquals("Picture", PictureRow.label(0, 1))
        assertEquals("6 pictures, scroll sideways for more", PictureRow.rowLabel(6))
    }

    @Test fun ratioNeedsBothSides() {
        assertEquals(2f, PictureRow.ratio(200, 100))
        assertNull(PictureRow.ratio(200, null))
        assertNull(PictureRow.ratio(0, 100))
    }
}
