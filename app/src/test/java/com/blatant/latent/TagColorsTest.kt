package com.blatant.latent

import androidx.compose.ui.graphics.Color
import com.blatant.latent.data.PublicGroups
import com.blatant.latent.data.TagColors
import com.blatant.latent.data.TagStyle
import com.blatant.latent.data.TagStyles
import com.blatant.latent.feature.group.groupBannerColors
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagColorsTest {

    private fun json(s: String) = Json.parseToJsonElement(s)
    private fun argb(hex: Long) = hex.toInt()

    @Test fun `wire hex without hash parses opaque`() {
        assertEquals(argb(0xFF1A2B3C), TagStyles.colorArgb("1a2b3c"))
        assertEquals(argb(0xFF1A2B3C), TagStyles.colorArgb("#1A2B3C"))
        assertEquals(argb(0x801A2B3C), TagStyles.colorArgb("801A2B3C"))
        assertEquals(argb(0xFF000000), TagStyles.colorArgb("000000"))
    }

    @Test fun `null blank and junk colours fall back`() {
        assertNull(TagStyles.colorArgb(null as String?))
        assertNull(TagStyles.colorArgb(""))
        assertNull(TagStyles.colorArgb("zzzzzz"))
        assertNull(TagStyles.colorArgb(json("null")))
    }

    @Test fun `tag_styles_v3 rows keep label colour and order`() {
        val styles = TagStyles.parse(json("""[{"label":"Math","color":"4F9D9D"},{"label":"Bio","color":"c4677e"}]"""))
        assertEquals(listOf("Math", "Bio"), styles.styles.map { it.tag })
        assertEquals(argb(0xFF4F9D9D), styles.argb("math"))
        assertEquals(argb(0xFFC4677E), styles.argb("Bio"))
        assertNull(styles.argb("Chem"))
    }

    @Test fun `encode decode round trip`() {
        val styles = TagStyles(listOf(TagStyle("Math", argb(0xFF112233)), TagStyle("Art", argb(0x80445566), 1)))
        val back = TagStyles.decode(styles.encode())
        assertEquals(styles.styles.map { it.tag to it.colorArgb }, back.styles.map { it.tag to it.colorArgb })
        assertTrue(TagStyles.decode("garbage\nno-tab").isEmpty)
    }

    @Test fun `merge keeps first colour and appends new tags`() {
        val mine = TagStyles(listOf(TagStyle("Math", 1)))
        val theirs = TagStyles(listOf(TagStyle("math", 2), TagStyle("Bio", 3)))
        val merged = mine.mergedWith(theirs)
        assertEquals(1, merged.argb("Math"))
        assertEquals(3, merged.argb("Bio"))
        assertEquals(listOf("Math", "Bio"), merged.styles.map { it.tag })
    }

    @Test fun `with restyles in place`() {
        val styles = TagStyles(listOf(TagStyle("Math", 1), TagStyle("Bio", 2, 1)))
        val next = styles.with("bio", 9)
        assertEquals(9, next.argb("Bio"))
        assertEquals(listOf("Math", "Bio"), next.styles.map { it.tag })
        assertTrue(styles.with("Math", 1) === styles)
        assertEquals(5, styles.with("Chem", 5).argb("chem"))
    }

    @Test fun `viewer colours win over friends`() {
        val owners = mapOf(
            "friend" to TagStyles(listOf(TagStyle("Math", 2), TagStyle("Bio", 3))),
            "me" to TagStyles(listOf(TagStyle("Math", 1))),
        )
        val merged = TagColors.mergeForViewer(owners, "me")
        assertEquals(1, merged.argb("Math"))
        assertEquals(3, merged.argb("Bio"))
        assertEquals(2, TagColors.mergeForViewer(owners, "friend").argb("Math"))
    }

    @Test fun `owner cache round trip`() {
        val owners = mapOf(
            "u1" to TagStyles(listOf(TagStyle("Math", argb(0xFF010203)))),
            "u2" to TagStyles(listOf(TagStyle("Bio", argb(0xFF040506)), TagStyle("Art", argb(0xFF070809), 1))),
        )
        val back = TagColors.decodeCache(TagColors.encodeCache(owners))
        assertEquals(setOf("u1", "u2"), back.keys)
        assertEquals(argb(0xFF070809), back["u2"]!!.argb("Art"))
        assertTrue(TagColors.decodeCache(null).isEmpty())
    }

    @Test fun `friend_session_stats_v3 work_type_color with nulls`() {
        val body = json(
            """
            {"total_secs": 3600, "by_work_type": [
              {"work_type_label":"Math","work_type_color":"8fae72","secs":1200},
              {"work_type_label":"Bio","work_type_color":null,"secs":600},
              {"work_type":{"label":"Art","color":"e8c95f"},"secs":100}
            ]}
            """.trimIndent()
        )
        val styles = TagColors.parseWorkTypeColors(body)
        assertEquals(argb(0xFF8FAE72), styles.argb("Math"))
        assertNull(styles.argb("Bio"))
        assertEquals(argb(0xFFE8C95F), styles.argb("Art"))
        // Numbers outside a colour key are never read as colours.
        assertNull(styles.argb("total_secs"))
    }

    @Test fun `public_groups_v2 banner colours`() {
        val groups = PublicGroups.parse(
            json(
                """[
                  {"id":"g1","name":"Night Owls","subject":"Math","banner_colors":["7b8cff","a07add","e0a47c"]},
                  {"id":"g2","name":"Bio Crew","subject":null,"banner_colors":null},
                  {"id":"g3","name":"","banner_colors":["ffffff"]}
                ]"""
            )
        )
        assertEquals(listOf("Night Owls", "Bio Crew"), groups.map { it.name })
        assertEquals(listOf(argb(0xFF7B8CFF), argb(0xFFA07ADD), argb(0xFFE0A47C)), groups[0].bannerColors)
        assertEquals("Math", groups[0].subject)
        assertTrue(groups[1].bannerColors.isEmpty())
        assertNull(groups[1].subject)
        assertEquals(listOf(argb(0xFF112233), argb(0xFF445566)), PublicGroups.bannerColors(json("\"{112233,445566}\"")))
        assertEquals(listOf(argb(0xFF112233)), PublicGroups.bannerColors(json("""["112233", null, "nope"]""")))
    }

    @Test fun `group banner uses server gradient then subject fallback`() {
        val server = groupBannerColors(listOf(argb(0xFF7B8CFF), argb(0xFFA07ADD)), Color.Red)
        assertEquals(listOf(Color(0xFF7B8CFF), Color(0xFFA07ADD)), server)
        assertEquals(2, groupBannerColors(listOf(argb(0xFF7B8CFF)), Color.Red).size)
        assertEquals(Color(0xFF7B8CFF), groupBannerColors(listOf(argb(0xFF7B8CFF)), Color.Red).first())
        assertEquals(2, groupBannerColors(emptyList(), Color.Red).size)
    }
}
