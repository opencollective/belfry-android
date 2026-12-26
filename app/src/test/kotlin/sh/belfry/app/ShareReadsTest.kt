package sh.belfry.app

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.people.PrivacyScreen
import sh.belfry.app.ui.people.ShareReads
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.receipts.ReceiptGates

/** The test app's switch: on by default, off keeps what I read on this phone; the real app doesn't have it. */
class ShareReadsTest : DemoShots() {
    private val app get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    @After fun back() { ReceiptGates.readMarks = true }

    @Test
    fun theSwitch() {
        assertTrue("on by default", ShareReads.on(app))
        compose.setContent { BelfryTheme { InDemo { PrivacyScreen(testApp = true) } } }
        compose.onNodeWithTag("privacy-share-reads").performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(ShareReads.on(app)); assertFalse(ReceiptGates.readMarks)
        compose.onNodeWithTag("privacy-share-reads").performClick()
        compose.waitForIdle()
        assertTrue(ShareReads.on(app)); assertTrue(ReceiptGates.readMarks)
    }

    @Test
    fun theRealAppHasNoSuchSwitch() {
        compose.setContent { BelfryTheme { InDemo { PrivacyScreen(testApp = false) } } }
        compose.onAllNodesWithTag("privacy-share-reads").assertCountEquals(0)
    }
}
