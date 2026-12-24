package com.blatant.latent

import com.blatant.latent.data.remote.clipCacheKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ClipCacheKeyTest {
    private val clip = "https://r2.example/latent-media/u1/s1.mp4"

    @Test fun reSignedLinksShareOneEntry() {
        val a = clipCacheKey("$clip?X-Amz-Date=1&X-Amz-Signature=aaa")
        val b = clipCacheKey("$clip?X-Amz-Date=2&X-Amz-Signature=bbb")
        assertEquals(a, b)
        assertEquals(clip, a)
    }

    @Test fun differentClipsNeverShare() {
        assertNotEquals(
            clipCacheKey("$clip?X-Amz-Signature=a"),
            clipCacheKey("https://r2.example/latent-media/u1/s2.mp4?X-Amz-Signature=a"),
        )
    }

    @Test fun unsignedQueriesAreKept() {
        val url = "https://host/file?id=7&alt=media"
        assertEquals(url, clipCacheKey(url))
        assertEquals(clip, clipCacheKey(clip))
    }
}
