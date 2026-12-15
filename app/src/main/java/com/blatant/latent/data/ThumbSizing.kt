package com.blatant.latent.data

import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.size.Size

/**
 * Feed cards ask Coil to fill a full-width 4:5 card. Without a cap that decodes
 * a 1080x1350 bitmap (~5.8 MB) per poster on a 1080p phone, when the visible
 * card is only ever shown at that size and half the pixels decode in a quarter
 * of the time. Feed posters use the stable `thumb-<sessionId>` memory/disk
 * cache key; other images (avatars, detail stills) keep their requested size.
 */
object ThumbSizing {

    private val FeedPosterSize = Size(540, 675)

    fun install(context: Context) {
        SingletonImageLoader.setSafe { ctx ->
            ImageLoader.Builder(ctx)
                .components { add(FeedPosterInterceptor()) }
                .build()
        }
    }

    private class FeedPosterInterceptor : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val request = chain.request
            if (request.memoryCacheKey?.startsWith("thumb-") == true) {
                val resized = request.newBuilder().size(FeedPosterSize).build()
                return chain.withRequest(resized).withSize(FeedPosterSize).proceed()
            }
            return chain.proceed()
        }
    }
}
