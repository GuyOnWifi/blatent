package com.blatant.latent

import com.blatant.latent.core.ui.parseMentions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parsing of `@handle` mentions in feed notes and comments. */
class MentionTextTest {

    @Test
    fun findsHandleInCommentText() {
        val text = "wtf is a final latent grind never stops @oonna im comin"
        val mentions = parseMentions(text)
        assertEquals(1, mentions.size)
        assertEquals("oonna", mentions[0].handle)
        assertEquals("@oonna", text.substring(mentions[0].range.first, mentions[0].range.last + 1))
    }

    @Test
    fun allowsLettersDigitsUnderscoreAndDot() {
        val text = "@daniel.smith_2 and @A9_b.c"
        assertEquals(listOf("daniel.smith_2", "A9_b.c"), parseMentions(text).map { it.handle })
    }

    @Test
    fun stripsLeadingAtAndKeepsRanges() {
        val text = "hey @oonna and @tjl61qs6zp!"
        val mentions = parseMentions(text)
        assertEquals(listOf("oonna", "tjl61qs6zp"), mentions.map { it.handle })
        assertEquals("@oonna", text.substring(mentions[0].range.first, mentions[0].range.last + 1))
        assertEquals("@tjl61qs6zp", text.substring(mentions[1].range.first, mentions[1].range.last + 1))
    }

    @Test
    fun ignoresBareAtSignsAndPlainText() {
        assertTrue(parseMentions("no mentions here").isEmpty())
        assertTrue(parseMentions("@ handle").isEmpty())
        assertTrue(parseMentions("hello @").isEmpty())
    }

    @Test
    fun ignoresEmailsAndDoesNotEatTrailingSentencePunctuation() {
        assertTrue(parseMentions("email me at oonna@example.com").isEmpty())
        val sentence = parseMentions("nice work @oonna.")
        assertEquals(listOf("oonna"), sentence.map { it.handle })
        assertEquals("@oonna", sentence[0].let { "nice work @oonna.".substring(it.range) })
        assertEquals(listOf("oonna"), parseMentions("(@oonna), yes").map { it.handle })
    }
}
