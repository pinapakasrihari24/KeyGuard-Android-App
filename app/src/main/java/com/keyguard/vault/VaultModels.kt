package com.keyguard.vault

import kotlinx.serialization.Serializable
import java.security.SecureRandom
import java.util.UUID

@Serializable
data class PasswordHistoryRecord(
    val password: String,
    val changedAt: Long = System.currentTimeMillis()
)

@Serializable
data class CustomField(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val value: String,
    val isHidden: Boolean = false
)

@Serializable
data class LoginCredential(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val websiteOrApp: String = "",
    val username: String,
    val password: String,
    val totpSecret: String = "",
    val category: String = "Personal",
    val folder: String = "Default",
    val notes: String = "",
    val customFields: List<CustomField> = emptyList(),
    val isFavorite: Boolean = false,
    val isPinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val passwordUpdatedAt: Long = System.currentTimeMillis(),
    val expiryDays: Int = 0,
    val history: List<PasswordHistoryRecord> = emptyList()
)

@Serializable
data class SecureNote(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val content: String,
    val folder: String = "Default",
    val isFavorite: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
data class PaymentCard(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val cardholderName: String,
    val cardNumber: String,
    val expiryMonthYear: String,
    val cvv: String,
    val pin: String = "",
    val network: String = "Visa",
    val isFavorite: Boolean = false,
    val notes: String = ""
)

@Serializable
data class IdentityItem(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val fullName: String,
    val email: String = "",
    val phone: String = "",
    val idNumber: String = "",
    val address: String = "",
    val isFavorite: Boolean = false,
    val notes: String = ""
)

@Serializable
data class VaultDatabase(
    val schemaVersion: Int = 4,
    val logins: List<LoginCredential> = emptyList(),
    val notes: List<SecureNote> = emptyList(),
    val cards: List<PaymentCard> = emptyList(),
    val identities: List<IdentityItem> = emptyList(),
    val folders: List<String> = listOf("Default", "Personal", "Work", "Finance")
)

enum class PasswordStrength(val label: String, val score: Float) {
    WEAK("Weak", 0.25f),
    FAIR("Fair", 0.50f),
    STRONG("Strong", 0.78f),
    VAULT_GRADE("Vault-Grade", 1.0f)
}

enum class AutoLockOption(val label: String, val millis: Long) {
    IMMEDIATE("Immediate", 0L),
    SEC_30("30 seconds", 30_000L),
    MIN_1("1 minute", 60_000L),
    MIN_5("5 minutes", 300_000L),
    MIN_15("15 minutes", 900_000L)
}

object PasswordTools {
    val CATEGORIES = listOf("Personal", "Banking", "Work", "Email", "Social", "Shopping", "Dev")

    // Curated offline Diceware-style wordlist for high-entropy memorable passphrases
    private val WORDLIST = listOf(
        "anchor", "apricot", "arctic", "aspen", "atlas", "aurora", "autumn", "badger",
        "bamboo", "beacon", "bison", "blossom", "boulder", "breeze", "bronze", "canyon",
        "cedar", "chalice", "cipher", "citadel", "clover", "cobalt", "comet", "compass",
        "condor", "copper", "coral", "cosmos", "crimson", "crystal", "cypress", "dagger",
        "delta", "dolphin", "dragon", "drizzle", "eclipse", "ember", "emerald", "falcon",
        "feather", "fjord", "flint", "forest", "fortress", "fossil", "galaxy", "garnet",
        "geyser", "glacier", "granite", "griffin", "harbor", "harvest", "hazel", "helium",
        "horizon", "hunter", "iceberg", "indigo", "island", "ivory", "jackal", "jaguar",
        "jasper", "juniper", "kestrel", "kingdom", "lagoon", "lantern", "laurel", "legend",
        "leopard", "liberty", "linden", "lotus", "lumen", "magnet", "mango", "marble",
        "meadow", "mercury", "meteor", "mirage", "monarch", "monsoon", "mosaic", "nebula",
        "nectar", "neptune", "nickel", "nimbus", "nomad", "nutmeg", "oasis", "obsidian",
        "octave", "olive", "omega", "onyx", "opal", "oracle", "orbit", "orchid",
        "osprey", "otter", "paladin", "panther", "papaya", "paradox", "pebble", "pelican",
        "phantom", "phoenix", "pioneer", "planet", "plasma", "platinum", "polar", "prism",
        "pulsar", "python", "quartz", "quasar", "quiver", "radiant", "raptor", "raven",
        "redwood", "relic", "rhythm", "ribbon", "ridge", "river", "rocket", "ruby",
        "saffron", "salmon", "sapphire", "saturn", "scarlet", "scepter", "sequoia", "shadow",
        "shield", "sierra", "signal", "silver", "solstice", "sonar", "sparrow", "spectra",
        "sphinx", "spiral", "spruce", "starlight", "stellar", "storm", "summit", "sunrise",
        "sylvan", "talon", "tempest", "terra", "thistle", "thunder", "tiger", "timber",
        "titanium", "topaz", "torrent", "trident", "tundra", "turbine", "twilight", "umber",
        "valiant", "valley", "vanguard", "vector", "velvet", "venture", "verbena", "vertex",
        "vesper", "viking", "violet", "vortex", "voyager", "walnut", "warden", "whisper",
        "wildfire", "willow", "winter", "wizard", "wolf", "zenith", "zephyr", "zircon"
    )

    fun evaluateStrength(password: String): PasswordStrength {
        if (password.isEmpty()) return PasswordStrength.WEAK
        var points = 0
        if (password.length >= 8) points++
        if (password.length >= 12) points++
        if (password.length >= 16) points++
        if (password.any { it.isUpperCase() }) points++
        if (password.any { it.isLowerCase() }) points++
        if (password.any { it.isDigit() }) points++
        if (password.any { !it.isLetterOrDigit() }) points++

        return when {
            points >= 6 -> PasswordStrength.VAULT_GRADE
            points >= 4 -> PasswordStrength.STRONG
            points >= 3 -> PasswordStrength.FAIR
            else -> PasswordStrength.WEAK
        }
    }

    fun isExpired(entry: LoginCredential, now: Long = System.currentTimeMillis()): Boolean {
        if (entry.expiryDays <= 0) return false
        val expiryMillis = entry.expiryDays * 24L * 60L * 60L * 1000L
        return (now - entry.passwordUpdatedAt) >= expiryMillis
    }

    fun findDuplicatePasswordIds(logins: List<LoginCredential>): Set<String> {
        return logins
            .groupBy { it.password }
            .filter { it.key.isNotEmpty() && it.value.size > 1 }
            .values
            .flatten()
            .map { it.id }
            .toSet()
    }

    fun generatePassword(
        length: Int = 20,
        useUpper: Boolean = true,
        useLower: Boolean = true,
        useDigits: Boolean = true,
        useSymbols: Boolean = true,
        excludeAmbiguous: Boolean = false
    ): String {
        val ambiguous = setOf('O', '0', 'I', 'l', '1')
        val rawPool = buildString {
            if (useUpper) append("ABCDEFGHIJKLMNOPQRSTUVWXYZ")
            if (useLower) append("abcdefghijklmnopqrstuvwxyz")
            if (useDigits) append("0123456789")
            if (useSymbols) append("!@#\$%^&*()-_=+[]{}?")
        }.ifEmpty { "abcdefghijklmnopqrstuvwxyz0123456789" }

        val pool = if (excludeAmbiguous) rawPool.filterNot { it in ambiguous } else rawPool
        val random = SecureRandom()
        return (1..length)
            .map { pool[random.nextInt(pool.length)] }
            .joinToString("")
    }

    fun generatePassphrase(
        wordCount: Int = 4,
        separator: String = "-",
        capitalize: Boolean = true,
        includeNumber: Boolean = true
    ): String {
        val random = SecureRandom()
        val words = (1..wordCount.coerceIn(3, 8)).map {
            val w = WORDLIST[random.nextInt(WORDLIST.size)]
            if (capitalize) w.replaceFirstChar { it.uppercase() } else w
        }.toMutableList()
        if (includeNumber) {
            val idx = random.nextInt(words.size)
            words[idx] = words[idx] + (10 + random.nextInt(90))
        }
        return words.joinToString(separator)
    }
}
