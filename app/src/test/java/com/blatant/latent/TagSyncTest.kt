package com.blatant.latent

import com.blatant.latent.data.TagSync
import com.blatant.latent.data.TagType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagSyncTest {

    private fun json(s: String) = Json.parseToJsonElement(s)

    @Test fun `wire colors are six lowercase hex digits without hash`() {
        assertEquals("c9704a", TagSync.wireColor("#C9704A"))
        assertEquals("8fae72", TagSync.wireColor("8fae72"))
        assertEquals("1a2b3c", TagSync.wireColor("ff1A2B3C"))
        assertEquals(TagSync.DEFAULT_COLOR, TagSync.wireColor("not-a-color"))
        assertEquals(6, TagSync.wireColor("e8c95f").length)
    }

    @Test fun `parses work_types rows order privacy and tombstones`() {
        val set = TagSync.parseWorkTypes(json("""
            [
              {"label":"Reading","color":"#E8C95F","symbol":"tag.fill","sort_order":2,"is_private":false,"archived_at":null,"deleted_at":null},
              {"label":"Math","color":"c9704a","symbol":"tag.fill","sort_order":0,"is_private":true,"archived_at":null,"deleted_at":null},
              {"label":"Old","color":"8fae72","sort_order":1,"is_private":false,"archived_at":null,"deleted_at":"2026-01-01T00:00:00Z"},
              {"label":"Archived","color":"6e8ca8","sort_order":3,"archived_at":"2026-01-02T00:00:00Z","deleted_at":null},
              {"label":"","color":"ffffff"}
            ]
        """))
        assertEquals(listOf("Math", "Reading"), set.active.map { it.label })
        assertEquals(listOf(0, 1), set.active.map { it.sortOrder })
        assertEquals("c9704a", set.active[0].color)
        assertTrue(set.active[0].isPrivate)
        assertEquals("e8c95f", set.active[1].color)
        assertTrue("old" in set.retiredLabels)
        assertTrue("archived" in set.retiredLabels)
        assertFalse("math" in set.retiredLabels)
    }

    @Test fun `merge never loses server tags to an empty local list`() {
        val server = TagSync.WorkTypeSet(
            active = listOf(TagType("Math", "c9704a", sortOrder = 0), TagType("Other", "6e8ca8", sortOrder = 1)),
        )
        val merged = TagSync.merge(emptyList(), server)
        assertEquals(listOf("Math", "Other"), merged.map { it.label })
        assertEquals("c9704a", merged[0].color)
    }

    @Test fun `merge keeps server tags and appends local only tags, never resurrects retired`() {
        val server = TagSync.WorkTypeSet(
            active = listOf(TagType("Math", "c9704a", sortOrder = 0)),
            retiredLabels = setOf("old"),
        )
        val merged = TagSync.merge(listOf("math", "Old", "Reading", "Reading"), server)
        assertEquals("Math", merged[0].label)
        assertEquals("c9704a", merged[0].color)
        assertEquals(listOf("Math", "Reading"), merged.map { it.label })
        assertEquals(TagSync.PALETTE[1], merged[1].color)
        assertEquals(listOf(0, 1), merged.map { it.sortOrder })
    }

    @Test fun `push_tag_set payload matches native rpc`() {
        val args = TagSync.pushTagSetArgs(listOf(
            TagType("Math", "#C9704A", sortOrder = 0, isPrivate = true),
            TagType("Other", "6E8CA8", sortOrder = 3, isPrivate = false),
        ))
        val rows = args["rows"] as JsonArray
        assertEquals(2, rows.size)
        val first = rows[0].jsonObject
        assertEquals(setOf("label", "color", "symbol", "sort_order", "is_private"), first.keys)
        assertEquals("Math", first["label"]!!.jsonPrimitive.content)
        assertEquals("c9704a", first["color"]!!.jsonPrimitive.content)
        assertEquals("tag.fill", first["symbol"]!!.jsonPrimitive.content)
        assertEquals(0, first["sort_order"]!!.jsonPrimitive.int)
        assertTrue(first["is_private"]!!.jsonPrimitive.boolean)
        val second = rows[1].jsonObject
        assertEquals("6e8ca8", second["color"]!!.jsonPrimitive.content)
        assertEquals(3, second["sort_order"]!!.jsonPrimitive.int)
        assertFalse(second["is_private"]!!.jsonPrimitive.boolean)
    }

    @Test fun `edit pushes exactly the edited row`() {
        val args = TagSync.pushTagSetArgs(listOf(TagType("Reading", "e8c95f", sortOrder = 2, isPrivate = true)))
        val rows = (args["rows"] as JsonArray).map { it.jsonObject }
        assertEquals(1, rows.size)
        assertEquals("Reading", rows[0]["label"]!!.jsonPrimitive.content)
        assertEquals(2, rows[0]["sort_order"]!!.jsonPrimitive.int)
        assertTrue(rows[0]["is_private"]!!.jsonPrimitive.boolean)
    }

    @Test fun `rename reassign and tombstone payloads use native field names`() {
        val rename = TagSync.renameTagArgs("Math", "Further Maths")
        assertEquals("Math", rename["old_label"]!!.jsonPrimitive.content)
        assertEquals("Further Maths", rename["new_label"]!!.jsonPrimitive.content)

        val reassign = TagSync.reassignDeletedTagArgs("Math", "Other")
        assertEquals("Math", reassign["dead_label"]!!.jsonPrimitive.content)
        assertEquals("Other", reassign["catch_all_label"]!!.jsonPrimitive.content)
        assertEquals("Other", TagSync.reassignDeletedTagArgs("Math")["catch_all_label"]!!.jsonPrimitive.content)

        val tombstone = TagSync.tombstoneTagsArgs(listOf("Math", "Old"))
        assertEquals(listOf("Math", "Old"), (tombstone["labels"] as JsonArray).map { it.jsonPrimitive.content })
    }

    @Test fun `delete refuses Other and unknown tags and reindexes remaining rows`() {
        val tags = listOf(
            TagType("Math", "c9704a", sortOrder = 0),
            TagType("Other", "6e8ca8", sortOrder = 1),
            TagType("Reading", "e8c95f", sortOrder = 2),
        )
        assertNull(TagSync.remainingAfterDelete(tags, "Other"))
        assertNull(TagSync.remainingAfterDelete(tags, "other"))
        assertNull(TagSync.remainingAfterDelete(tags, "Nope"))
        val remaining = TagSync.remainingAfterDelete(tags, "math")!!
        assertEquals(listOf("Other", "Reading"), remaining.map { it.label })
        assertEquals(listOf(0, 1), remaining.map { it.sortOrder })
    }

    @Test fun `reorder keeps any stale-omitted server tag and ignores unknown names`() {
        val tags = listOf(
            TagType("Math", "c9704a", sortOrder = 0),
            TagType("Reading", "e8c95f", sortOrder = 1),
            TagType("Bio", "8fae72", sortOrder = 2),
        )
        val ordered = TagSync.reorder(tags, listOf("bio", "Ghost", "math"))
        assertEquals(listOf("Bio", "Math", "Reading"), ordered.map { it.label })
        assertEquals(listOf(0, 1, 2), ordered.map { it.sortOrder })
    }

    @Test fun `push rows include only server tags plus the explicit tag`() {
        val tags = listOf(
            TagType("Math", "c9704a", sortOrder = 0),
            TagType("Local", "8fae72", sortOrder = 1),
            TagType("Other", "6e8ca8", sortOrder = 2),
            TagType("Reading", "e8c95f", sortOrder = 3),
        )
        val server = setOf("math", "Other")

        // Creating a new tag sends server tags and that new tag, never local-only ones.
        assertEquals(
            listOf("Math", "Other", "Reading"),
            TagSync.pushableRows(tags, server, setOf("Reading")).map { it.label },
        )
        // Reordering never uploads unrelated local-only labels.
        assertEquals(
            listOf("Math", "Other"),
            TagSync.pushableRows(tags, server).map { it.label },
        )
        // Deleting a server tag pushes only what remains on the server.
        val remaining = TagSync.remainingAfterDelete(tags, "Math")!!
        assertEquals(
            listOf("Other"),
            TagSync.pushableRows(remaining, server).map { it.label },
        )
        // Explicitly editing a local-only tag adds that row to the server set.
        assertEquals(
            listOf("Math", "Local", "Other"),
            TagSync.pushableRows(tags, server, setOf("local")).map { it.label },
        )
    }

}
