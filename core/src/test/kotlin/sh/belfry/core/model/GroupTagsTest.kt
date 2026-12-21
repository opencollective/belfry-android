package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** CH-123: a group's hashtags. */
class GroupTagsTest {
    @Test fun words() {
        assertEquals("kitchen-tools", GroupTags.word("  #Kitchen Tools "))
        assertEquals(null, GroupTags.word(" # "))
        assertEquals(30, GroupTags.word("a".repeat(40))!!.length)
        assertEquals(listOf("garden", "ops"), GroupTags.parse("Garden, #ops, garden"))
        assertEquals(10, GroupTags.parse((1..12).joinToString(",") { "t$it" }).size)
    }

    @Test fun everyMetadataWriteKeepsThem() {
        val g = Group("pod-x-ab", "X", "", null, 0, 0, emptySet(), emptySet(), ChannelType.POD, null, false, null, emptyList(), false, tags = listOf("garden"))
        assertEquals(listOf(listOf("t", "garden")), Actions.groupMeta(g, about = "new").tags.filter { it[0] == "t" })
        assertEquals(listOf(listOf("t", "ops")), Actions.groupMeta(g, tagsNew = listOf("ops")).tags.filter { it[0] == "t" })
        val app = g.copy(id = "pod-apply-abcd1234")
        assertEquals(emptyList<List<String>>(), Actions.groupMeta(app).tags.filter { it[0] == "t" }, "an application's group carries none")
    }

    @Test fun chips() {
        fun g(id: String, vararg t: String) = Group(id, id, "", null, 0, 0, emptySet(), emptySet(), ChannelType.POD, null, false, null, emptyList(), false, tags = t.toList())
        val gs = listOf(g("pod-a-11", "garden"), g("pod-b-22", "garden", "ops"), g("pod-apply-abcd1234"))
        assertEquals(listOf("All", "Applications", "#garden", "#ops"), GroupTags.chips(gs))
        assertEquals(listOf("pod-b-22"), GroupTags.filter(gs, "#ops").map { it.id })
        assertEquals(listOf("All", "#garden"), GroupTags.chips(gs.take(1)))
    }
}
