package com.blatant.latent.data

import com.blatant.latent.data.remote.Supabase
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** What the invite card shows once the backend answers. */
data class InviteState(
    /** This account's shareable code, used as https://trylatent.co/i/<code>. */
    val code: String?,
    /** Invites handed out so far (invite_codes.count). */
    val sent: Int,
    /** Friends who joined through this account's links (invite_redemptions rows). */
    val friends: Int?,
    val cap: Int = InviteRepository.CAP,
)

/**
 * The real invite ledger in the shared backend (probed against api.trylatent.co):
 *  - invite_codes(code, user_id, created_at, count): one row per account; `count`
 *    is how many invites that account has sent.
 *  - invite_redemptions(code, inviter_id, invitee_id, redeemed_at): one row per
 *    friend who joined through an invite.
 *
 * There is no per-user cap column and no RPC; the five-invite allowance is the
 * iPhone's product rule, so [CAP] mirrors it client-side. RLS only lets a
 * signed-in account read/write its own rows, so every call is defensive: null
 * means "the backend couldn't tell us", never "zero".
 */
object InviteRepository {

    const val CAP = 5
    private const val BASE = "https://trylatent.co/i/"

    /** Unambiguous 6-character codes, matching the links the iPhone hands out (/i/3NTWUJ). */
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    private val myId: String?
        get() = runCatching { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()

    fun linkFor(code: String): String = BASE + code

    /** Fetches the account's code and counts. Null when signed out, offline, or RLS says no. */
    suspend fun load(): InviteState? {
        if (!Supabase.enabled) return null
        val me = myId ?: return null
        val rows = runCatching {
            Supabase.client.from("invite_codes")
                .select(Columns.raw("code, count")) {
                    filter { eq("user_id", me) }
                    limit(1)
                }
                .decodeList<JsonObject>()
        }.getOrNull() ?: return null
        val row = rows.firstOrNull()
        val friends = runCatching {
            Supabase.client.from("invite_redemptions")
                .select(Columns.raw("code")) {
                    filter { eq("inviter_id", me) }
                    limit(200)
                }
                .decodeList<JsonObject>()
                .size
        }.getOrNull()
        return InviteState(code = row?.str("code"), sent = row?.long("count")?.toInt() ?: 0, friends = friends)
    }

    /**
     * Makes sure this account has a code without spending an invite, so the
     * share sheet can carry a real /i/<code> link and a cancelled sheet costs
     * nothing.
     */
    suspend fun ensureCode(state: InviteState): InviteState? {
        if (state.code != null) return state
        if (!Supabase.enabled) return null
        val me = myId ?: return null
        repeat(3) {
            val code = (1..6).map { ALPHABET.random() }.joinToString("")
            val ok = runCatching {
                Supabase.client.from("invite_codes").insert(buildJsonObject {
                    put("code", code)
                    put("user_id", me)
                    put("count", state.sent)
                })
            }.isSuccess
            if (ok) return state.copy(code = code)
        }
        return null
    }

    /** Spends one invite slot after the chooser reported a real share. */
    suspend fun recordShare(state: InviteState): InviteState? {
        if (state.sent >= CAP) return state
        if (!Supabase.enabled) return null
        val me = myId ?: return null
        val next = state.sent + 1
        val ok = runCatching {
            Supabase.client.from("invite_codes").update(buildJsonObject {
                put("count", next)
            }) { filter { eq("user_id", me) } }
        }.isSuccess
        return if (ok) state.copy(sent = next) else null
    }
}

private fun JsonObject.prim(key: String): JsonPrimitive? =
    (this[key] as? JsonElement)?.takeIf { it !is JsonNull } as? JsonPrimitive

private fun JsonObject.str(key: String): String? = prim(key)?.contentOrNull
private fun JsonObject.long(key: String): Long? = prim(key)?.longOrNull
