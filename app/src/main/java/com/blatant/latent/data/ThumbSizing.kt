package com.blatant.latent.data

import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageResult
import coil3.size.Size

/**
 * Feed cards ask Coil to fill a full-width 4:5 card. Without a cap that can
 * decode a 1080-wide bitmap (~4-6 MB) per poster when half that width is plenty
 * on a 1080p phone. Feed posters use the stable `thumb-<sessionId>` memory/disk
 * cache key; other images (avatars, detail stills) keep their requested size.
 */
object ThumbSizing {

    private val FeedPosterSize = Size(540, 960)

    fun install(context: Context) {
        SingletonImageLoader.setSafe { ctx ->
            ImageLoader.Builder(ctx)
                .components {
                    add(FeedPosterInterceptor())
                    add(OkHttpNetworkFetcherFactory())
                }
                .build()
        }
    }

    private class FeedPosterInterceptor : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val request = chain.request
            if (request.memoryCacheKey?.startsWith("thumb-") == true) {
                return chain.withSize(FeedPosterSize).proceed()
            }
            return chain.proceed()
        }
    }
}
