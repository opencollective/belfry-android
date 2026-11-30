package sh.belfry.core.net

import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sh.belfry.core.model.CardForm
import sh.belfry.core.model.CardKind
import sh.belfry.core.model.Cards

/** §29 (ENC-17): the phone's model as people know it, on every body that makes a session. */
class DeviceModelTest {
    @Test fun theModelAsPeopleKnowIt() {
        assertEquals("Pixel 8", DeviceModel.tidy("Google", "Pixel 8"))
        assertEquals("OnePlus 12", DeviceModel.tidy("OnePlus", "OnePlus 12"))
        assertEquals("Samsung SM-S921B", DeviceModel.tidy("samsung", "SM-S921B"))
        assertEquals("Fairphone FP5", DeviceModel.tidy("Fairphone", "FP5"))
        assertEquals("Onyx", DeviceModel.tidy("Onyx", ""))
        assertEquals("Tab Ultra C", DeviceModel.tidy("unknown", " Tab\tUltra  C "))
        assertEquals("A B", DeviceModel.tidy("", "A·B"))
        assertEquals(40, DeviceModel.tidy("Maker", "M".repeat(80))!!.length)
        assertNull(DeviceModel.tidy(null, null))
        assertNull(DeviceModel.tidy(" ", "\n"))
    }

    @Test fun sentOnlyWhenKnown() {
        val before = DeviceModel.name
        try {
            DeviceModel.name = null
            assertEquals("{}", buildJsonObject { DeviceModel.into(this) }.toString())
            DeviceModel.name = "Pixel 8"
            assertEquals("""{"device":"Pixel 8"}""", buildJsonObject { DeviceModel.into(this) }.toString())
            val f = CardForm(email = "dev@example.org", name = "Dev", title = "Tool library", about = "Borrow drills.")
            assertEquals("Pixel 8", Cards.startBody(CardKind.GROUP, f)["device"].toString().trim('"'))
            assertEquals("Pixel 8", Cards.verifyBody(CardKind.GROUP, f, "123456")["device"].toString().trim('"'))
        } finally { DeviceModel.name = before }
    }
}
