package com.blatant.latent.data

import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.runCatchingCancellable
import kotlinx.coroutines.withTimeoutOrNull
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.serialization.json.JsonArray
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
 *  - invite_codes(code, user_id, created_at): one row per account that has a
 *    share code (SELECT only for clients).
 *  - invite_redemptions(code, inviter_id, invitee_id, redeemed_at): one row per
 *    friend who joined through an invite.
 *
 *  - rpc my_access() → { invite_code, ... }: the code the iPhone shows. Asked
 *    first so both apps hand out the same link; when it is null,
 *    [ensureCode] asks reserve_invite_code for a shareable code (authenticated
 *    users have no INSERT on invite_codes).
 *  - rpc invite_code_owner(p_code) → who a scanned /i/<code> belongs to.
 *
 * There is no per-user cap column; the five-invite allowance is the iPhone's
 * product rule, so [CAP] mirrors it client-side. RLS only lets a
 * signed-in account read/write its own rows, so every call is defensive: null
 * means "the backend couldn't tell us", never "zero".
 */
object InviteRepository {

    const val CAP = 5
    private const val BASE = "https://trylatent.co/i/"

    private val myId: String?
        get() = runCatching { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()

    fun linkFor(code: String): String = BASE + code

    /** Fetches the account's code and counts. Null when signed out, offline, or RLS says no. */
    suspend fun load(): InviteState? {
        if (!Supabase.enabled) return null
        val me = myId ?: return null
        val rows = runCatching {
            Supabase.client.from("invite_codes")
                .select(Columns.raw("code")) {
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
        return InviteState(code = row?.str("code"), sent = 0, friends = friends)
    }

    /** (user id, code) from the last my_access answer; the code never changes for an account. */
    @Volatile private var accessCode: Pair<String, String>? = null

    /** The account's invite code as the backend (and the iPhone) knows it, via rpc my_access. */
    suspend fun accessCode(): String? {
        if (!Supabase.enabled) return null
        val me = myId ?: return null
        accessCode?.let { (owner, code) -> if (owner == me) return code }
        val element = runCatchingCancellable {
            withTimeoutOrNull(10_000) { Supabase.client.postgrest.rpc("my_access").decodeAs<JsonElement>() }
        }.getOrNull() ?: return null
        val code = inviteCodeIn(element) ?: return null
        accessCode = me to code
        return code
    }

    /** The code to share: my_access first, then the invite_codes row, then a fresh one. */
    suspend fun currentCode(): String? {
        accessCode()?.let { return it }
        val state = load() ?: return null
        return ensureCode(state)?.code
    }

    /** Who owns a scanned code, or null when the backend can't say (unknown code, offline). */
    suspend fun ownerOf(code: String): InviteOwner? {
        if (!Supabase.enabled || myId == null) return null
        val element = runCatchingCancellable {
            withTimeoutOrNull(10_000) {
                Supabase.client.postgrest.rpc("invite_code_owner", buildJsonObject { put("p_code", code) })
                    .decodeAs<JsonElement>()
            }
        }.getOrNull() ?: return null
        return ownerIn(element)
    }

    /**
     * Makes sure this account has a code without spending an invite, so the
     * share sheet can carry a real /i/<code> link and a cancelled sheet costs
     * nothing. my_access is asked first so the link matches the iPhone's; when
     * the account has no code yet, [reserve_invite_code] mints one (the table
     * insert is closed to authenticated users).
     */
    suspend fun ensureCode(state: InviteState): InviteState? {
        accessCode()?.let { return state.copy(code = it) }
        if (state.code != null) return state
        if (!Supabase.enabled) return null
        val me = myId ?: return null
        reservedCode?.let { (owner, code) -> if (owner == me) return state.copy(code = code) }
        val element = runCatchingCancellable {
            withTimeoutOrNull(10_000) {
                Supabase.client.postgrest.rpc("reserve_invite_code").decodeAs<JsonElement>()
            }
        }.getOrNull() ?: return null
        val code = inviteCodeIn(element) ?: return null
        reservedCode = me to code
        return state.copy(code = code)
    }

    /** A code minted through reserve_invite_code when the account had none yet. */
    @Volatile private var reservedCode: Pair<String, String>? = null

    /** Spends one invite slot after the chooser reported a real share. */
    suspend fun recordShare(state: InviteState): InviteState? {
        if (state.sent >= CAP) return state
        return state.copy(sent = state.sent + 1)
    }
}

/** Who a scanned invite code belongs to; either field may be missing depending on the RPC's shape. */
data class InviteOwner(val id: String?, val handle: String?)

/** my_access may answer with an object, a one-row array, or (older shape) the bare code. */
internal fun inviteCodeIn(e: JsonElement): String? = when (e) {
    is JsonArray -> e.firstNotNullOfOrNull { inviteCodeIn(it) }
    is JsonObject -> e.str("invite_code") ?: e.str("code")
    is JsonPrimitive -> e.contentOrNull?.takeIf { e.isString && it.isNotBlank() }
    else -> null
}?.trim()?.takeIf { it.isNotEmpty() }

/** invite_code_owner may return a bare uuid, a profile-ish row, or a one-row array. */
internal fun ownerIn(e: JsonElement): InviteOwner? = when (e) {
    is JsonArray -> e.firstNotNullOfOrNull { ownerIn(it) }
    is JsonObject -> {
        val id = e.str("user_id") ?: e.str("owner_id") ?: e.str("inviter_id") ?: e.str("id")
        val handle = e.str("username") ?: e.str("handle")
        if (id == null && handle == null) {
            // Single-column functions come back as { "invite_code_owner": ... }.
            e.values.singleOrNull()?.let { ownerIn(it) }
        } else InviteOwner(id, handle)
    }
    is JsonPrimitive -> e.contentOrNull?.takeIf { e.isString && it.isNotBlank() }?.let { InviteOwner(it, null) }
    else -> null
}

private fun JsonObject.prim(key: String): JsonPrimitive? =
    (this[key] as? JsonElement)?.takeIf { it !is JsonNull } as? JsonPrimitive

private fun JsonObject.str(key: String): String? = prim(key)?.contentOrNull
private fun JsonObject.long(key: String): Long? = prim(key)?.longOrNull
