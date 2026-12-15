package com.blatant.latent.feature.auth

import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.local.ProfileRow
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.friends.FriendsRepository
import io.github.jan.supabase.auth.auth

/**
 * Sign out and forget whose account this was: the friend lists and the cached
 * "me" profile (handle, name, friend count) are the previous account's, so a signed-out
 * profile page must not keep showing them. Sessions recorded on this phone stay; they
 * belong to the device.
 */
suspend fun signOutAndClear() {
    if (Supabase.enabled) runCatching { Supabase.client.auth.signOut() }
    FriendsRepository.clear()
    runCatching { com.blatant.latent.feature.activity.ActivityRepository.clear() }
    runCatching { com.blatant.latent.feature.messages.MessagesRepository.clear() }
    runCatching { SocialRepository.shared.clearLocal() }
    runCatching {
        AppDatabase.instance.profileDao().upsert(
            ProfileRow(
                id = "me", handle = "", displayName = "", avatarUrl = null, bio = null,
                kudos = 0, friendsCount = null, allTimeSec = null, longestSec = null,
            )
        )
    }
}
