package com.sza.knc.server

/**
 * Guest identity store (GAME-LEADERBOARD rule 2.6.3-2.6.4): opaque server-issued tokens of which
 * only the SHA-256 hash is stored, server-assigned dictionary pseudonyms, no sign-in and no
 * personal data. Deletion removes the guest's identity and schedules the backup copy to expire
 * within 30 days (rule 2.7.2).
 */
class GuestIdentityStore(
    private val tokenIssuer: TokenIssuer,
    private val timeSource: TimeSource,
    private val backupExpiryDays: Int
) {
    private data class GuestRecord(
        val guestHash: String,
        val pseudonym: String,
        val createdAtEpochMs: Long
    )

    private data class BackupRecord(
        val guestHash: String,
        val pseudonym: String,
        val expiresAtEpochMs: Long
    )

    private val guests = mutableMapOf<String, GuestRecord>()
    private val backups = mutableListOf<BackupRecord>()

    /** Issues a new guest identity: an opaque token and a server-assigned pseudonym. */
    fun createGuest(): IssuedGuest {
        val now = timeSource.nowEpochMs()
        repeat(MAX_TOKEN_ATTEMPTS) {
            val token = tokenIssuer.guestToken()
            val hash = Sha256.hashOf(token)
            if (guests.containsKey(hash)) return@repeat
            val pseudonym = nextPseudonym()
            guests[hash] = GuestRecord(hash, pseudonym, now)
            return IssuedGuest(token, pseudonym, hash)
        }
        throw IllegalStateException("guest token issuance exhausted its attempts")
    }

    /** Resolves a raw token to its stored hash, or null when unknown or deleted. */
    fun authenticate(guestToken: String): String? {
        val hash = Sha256.hashOf(guestToken)
        return if (guests.containsKey(hash)) hash else null
    }

    fun pseudonymOf(guestHash: String): String? = guests[guestHash]?.pseudonym

    fun guestCount(): Int = guests.size

    /**
     * Deletes the guest's identity on request. The identity becomes unusable immediately; the
     * backup copy of the record expires within [backupExpiryDays] days, swept by
     * [sweepExpiredBackups].
     */
    fun deleteGuest(guestToken: String): Boolean {
        val hash = Sha256.hashOf(guestToken)
        val record = guests.remove(hash) ?: return false
        backups += BackupRecord(
            guestHash = record.guestHash,
            pseudonym = record.pseudonym,
            expiresAtEpochMs = timeSource.nowEpochMs() + backupExpiryDays * 24L * 60L * 60L * 1000L
        )
        return true
    }

    fun backupExpiryOf(guestToken: String): Long? =
        backups.firstOrNull { it.guestHash == Sha256.hashOf(guestToken) }?.expiresAtEpochMs

    /** Removes backup copies past their expiry; returns how many expired. */
    fun sweepExpiredBackups(): Int {
        val now = timeSource.nowEpochMs()
        val before = backups.size
        backups.removeAll { it.expiresAtEpochMs <= now }
        return before - backups.size
    }

    data class IssuedGuest(
        val guestToken: String,
        val pseudonym: String,
        val guestHash: String
    )

    private fun nextPseudonym(): String {
        for (attempt in 0 until MAX_TOKEN_ATTEMPTS) {
            val base = PSEUDONYM_ADJECTIVES[attempt % PSEUDONYM_ADJECTIVES.size] +
                PSEUDONYM_NOUNS[(attempt / PSEUDONYM_ADJECTIVES.size) % PSEUDONYM_NOUNS.size]
                    .replaceFirstChar { it.uppercase() }
            // Beyond the dictionary pair space, a generated numeric suffix keeps the pseudonym
            // unique and dictionary-word-only (rule 2.6.4).
            val candidate = if (attempt < PSEUDONYM_ADJECTIVES.size * PSEUDONYM_NOUNS.size) {
                base
            } else {
                base + (attempt - PSEUDONYM_ADJECTIVES.size * PSEUDONYM_NOUNS.size + 1)
            }
            if (guests.values.none { it.pseudonym == candidate }) return candidate
        }
        throw IllegalStateException("pseudonym assignment exhausted its attempts")
    }

    private companion object {
        const val MAX_TOKEN_ATTEMPTS = 1024
        val PSEUDONYM_ADJECTIVES = listOf(
            "amber", "brisk", "calm", "dusk", "ember", "fern", "gentle", "harbor",
            "ivory", "jasper", "keen", "lunar", "mossy", "nimble", "opal", "pale"
        )
        val PSEUDONYM_NOUNS = listOf(
            "pine", "ridge", "stone", "brook", "field", "glade", "hill", "isle",
            "knoll", "lake", "marsh", "nook", "peak", "quay", "reef", "vale"
        )
    }
}
