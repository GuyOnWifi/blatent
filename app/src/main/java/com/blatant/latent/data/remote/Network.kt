package com.blatant.latent.data.remote

import kotlinx.coroutines.withTimeout

/**
 * A backend call gets a hard ceiling. A network that hangs (a train tunnel, a
 * proxy that never answers) must not leave a screen claiming to load forever:
 * it becomes an ordinary failure the caller can say something honest about.
 */
internal suspend fun <T> withNetworkTimeout(
    ms: Long = 10_000L,
    block: suspend () -> T,
): T = withTimeout(ms) { block() }

/**
 * Like [runCatching], but rethrows coroutine cancellation instead of swallowing it.
 * `runCatching` inside a Flow/LaunchedEffect turns cancellation into a failure
 * result, so cancelled work keeps running and then writes stale state.
 */
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}
