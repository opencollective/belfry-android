package sh.belfry.core.model

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.sha256Hex
import kotlin.test.Test
import kotlin.test.assertEquals

/** vectors/todo-files.json: belfry-ios branch ios-todocolumn 25cb5e2, byte for byte (never edit it here). CH-111's reader. */
class TodoFilesVectorsTest {
    private val v = Vectors.load("todo-files.json")

    @Test fun theFileIsIOSsOwn() {
        assertEquals("7266cd902c19c54b1b3c768793788229bbee3e94925dc5f0d4c99eef85eb9cc4", sha256Hex(Vectors.file("todo-files.json").readBytes()))
    }

    @Test fun everyCase() {
        val cases = v["cases"]!!.jsonArray
        assertEquals(7, cases.size)
        for (c in cases) {
            val o = c.jsonObject
            val name = o["name"]!!.jsonPrimitive.content
            val tags = o["tags"]!!.jsonArray.map { t -> t.jsonArray.map { it.jsonPrimitive.content } }
            val (title, files) = TodoFiles.read(o["content"]!!.jsonPrimitive.content, tags)
            assertEquals(o["title"]!!.jsonPrimitive.content, title, name)
            val want = o["files"]!!.jsonArray.map { f ->
                val fo = f.jsonObject
                fun s(k: String) = fo[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
                listOf(s("url"), s("m"), s("alt"), s("dim"))
            }
            val got = files.map { listOf(it.url, it.mime, it.name, if (it.w != null && it.h != null) "${it.w}x${it.h}" else null) }
            assertEquals(want, got, name)
        }
    }
}
