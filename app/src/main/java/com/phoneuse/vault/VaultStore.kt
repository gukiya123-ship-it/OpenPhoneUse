package com.phoneuse.vault

import android.content.Context
import com.phoneuse.security.KeystoreSecretBox
import com.phoneuse.security.SecretBox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

/** One saved sign-in. [site] is the app, site or service it belongs to; [key] is the package or host it fills on. */
@Serializable
data class VaultLogin(
    val id: String = "",
    val site: String = "",
    val username: String = "",
    val password: String = "",
    /** The package name or host the entry was saved for; used first when several entries match the screen. */
    val key: String = "",
)

/** One saved payment card. Only the last four digits are ever shown or sent to a model. */
@Serializable
data class VaultCard(
    val id: String = "",
    val name: String = "",
    val number: String = "",
    val expiry: String = "",
    val cvc: String = "",
    val holder: String = "",
)

/** Any other secret kept by name (an API key, a PIN, a door code). */
@Serializable
data class VaultSecret(
    val id: String = "",
    val name: String = "",
    val value: String = "",
    val note: String = "",
)

/** Everything in the vault; stored as one sealed blob, so no field of it is readable from the file. */
@Serializable
data class VaultData(
    val logins: List<VaultLogin> = emptyList(),
    val cards: List<VaultCard> = emptyList(),
    val secrets: List<VaultSecret> = emptyList(),
)

/** What a field can be filled with from one vault entry. */
enum class VaultField { USERNAME, PASSWORD, CARD_NUMBER, CARD_EXPIRY, CARD_CVC, VALUE }

/** One line of [VaultStore.summaries]: metadata only, never the secret itself. */
data class VaultSummary(
    val id: String,
    val kind: Kind,
    val title: String,
    val subtitle: String,
    /** Masked hint for the screen (the last four digits of a card, never the number). */
    val hint: String = "",
) {
    enum class Kind { LOGIN, CARD, SECRET }
}

/**
 * The user's vault on this phone: sign-ins, payment cards and named secrets, kept in one JSON blob sealed with the
 * Android Keystore key ([KeystoreSecretBox]) before it touches SharedPreferences. Nothing here leaves the device:
 * [summaries] is what a model may see (site, username, card name, last four digits), and the values themselves are
 * only handed to the screen by `vault_fill`, which types them in place.
 */
class VaultStore(
    context: Context,
    private val box: SecretBox = KeystoreSecretBox(KEYSTORE_ALIAS),
) {
    // v0.0.77: read on first use, not in the constructor: AppGraph creates this store on the main thread at startup.
    private val appContext = context.applicationContext
    private val prefs by lazy { appContext.getSharedPreferences("vault", Context.MODE_PRIVATE) }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var data: VaultData? = null

    private val _version = MutableStateFlow(0L)

    /** Bumped after every change, so screens redraw. */
    val version: StateFlow<Long> = _version.asStateFlow()

    /** Every entry as metadata, logins first: what the vault board shows and `vault_list` returns. */
    @Synchronized
    fun summaries(): List<VaultSummary> {
        val d = load()
        return d.logins.map {
            VaultSummary(it.id, VaultSummary.Kind.LOGIN, it.site.ifBlank { it.username }, it.username, maskUser(it.username))
        } + d.cards.map {
            VaultSummary(it.id, VaultSummary.Kind.CARD, it.name.ifBlank { com.phoneuse.i18n.tr("Card", "카드") }, it.holder.ifBlank { com.phoneuse.i18n.tr("Card", "카드") }, "•••• " + last4(it.number))
        } + d.secrets.map {
            VaultSummary(it.id, VaultSummary.Kind.SECRET, it.name, it.note, "••••")
        }
    }

    @Synchronized
    fun logins(): List<VaultLogin> = load().logins

    @Synchronized
    fun cards(): List<VaultCard> = load().cards

    @Synchronized
    fun secrets(): List<VaultSecret> = load().secrets

    @Synchronized
    fun count(): Int = load().let { it.logins.size + it.cards.size + it.secrets.size }

    /**
     * The login that fits [site] (a package name, a host, or the app's name as the user sees it). An exact key or
     * site match wins, then a site that contains the name; null when nothing fits.
     */
    @Synchronized
    fun loginFor(site: String?, appLabel: String? = null): VaultLogin? {
        val wanted = listOfNotNull(site, appLabel).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return null
        val all = load().logins
        fun matches(entry: VaultLogin, needle: String): Boolean {
            val key = entry.key.trim().lowercase()
            val name = entry.site.trim().lowercase()
            return key.isNotEmpty() && key == needle || name.isNotEmpty() && (name == needle || needle.contains(name) || name.contains(needle))
        }
        return all.firstOrNull { e -> wanted.any { matches(e, it) } }
            ?: all.firstOrNull { e -> wanted.any { w -> e.site.lowercase().split(' ', '.', '/', '·').any { it.isNotBlank() && w.contains(it) } } }
    }

    @Synchronized
    fun login(id: String): VaultLogin? = load().logins.firstOrNull { it.id == id }

    @Synchronized
    fun card(id: String): VaultCard? = load().cards.firstOrNull { it.id == id }

    @Synchronized
    fun secret(id: String): VaultSecret? = load().secrets.firstOrNull { it.id == id }

    /** Saves a sign-in: an entry for the same site and username is replaced, so a changed password is one entry. */
    @Synchronized
    fun saveLogin(site: String, username: String, password: String, key: String = ""): VaultLogin {
        val d = load()
        val cleanSite = site.trim().ifBlank { key.trim() }
        val existing = d.logins.firstOrNull {
            it.site.equals(cleanSite, ignoreCase = true) && it.username.equals(username.trim(), ignoreCase = true)
        }
        val entry = VaultLogin(existing?.id ?: newId(), cleanSite, username.trim(), password, key.trim().ifBlank { existing?.key ?: "" })
        val next = if (existing == null) d.logins + entry else d.logins.map { if (it.id == existing.id) entry else it }
        save(d.copy(logins = next))
        return entry
    }

    @Synchronized
    fun saveCard(name: String, number: String, expiry: String, cvc: String, holder: String = ""): VaultCard {
        val d = load()
        val digits = number.filter { it.isDigit() }
        val existing = d.cards.firstOrNull { it.number.filter { c -> c.isDigit() } == digits && digits.isNotEmpty() }
        val entry = VaultCard(existing?.id ?: newId(), name.trim(), digits, expiry.trim(), cvc.trim(), holder.trim())
        val next = if (existing == null) d.cards + entry else d.cards.map { if (it.id == existing.id) entry else it }
        save(d.copy(cards = next))
        return entry
    }

    @Synchronized
    fun saveSecret(name: String, value: String, note: String = ""): VaultSecret {
        val d = load()
        val existing = d.secrets.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
        val entry = VaultSecret(existing?.id ?: newId(), name.trim(), value, note.trim())
        val next = if (existing == null) d.secrets + entry else d.secrets.map { if (it.id == existing.id) entry else it }
        save(d.copy(secrets = next))
        return entry
    }

    @Synchronized
    fun delete(id: String): Boolean {
        val d = load()
        val next = d.copy(
            logins = d.logins.filterNot { it.id == id },
            cards = d.cards.filterNot { it.id == id },
            secrets = d.secrets.filterNot { it.id == id },
        )
        if (next == d) return false
        save(next)
        return true
    }

    /** The value of [field] in entry [id], for a fill inside the phone; null when the entry or field is missing. */
    @Synchronized
    fun valueOf(id: String, field: VaultField): String? = when (field) {
        VaultField.USERNAME -> login(id)?.username?.takeIf { it.isNotBlank() }
        VaultField.PASSWORD -> login(id)?.password?.takeIf { it.isNotBlank() }
        VaultField.CARD_NUMBER -> card(id)?.number?.takeIf { it.isNotBlank() }
        VaultField.CARD_EXPIRY -> card(id)?.expiry?.takeIf { it.isNotBlank() }
        VaultField.CARD_CVC -> card(id)?.cvc?.takeIf { it.isNotBlank() }
        VaultField.VALUE -> secret(id)?.value?.takeIf { it.isNotBlank() }
    }

    private fun load(): VaultData {
        data?.let { return it }
        val raw = prefs.getString(KEY_DATA, null)
        val decoded = raw?.let { box.open(it) }?.let { text ->
            runCatching { json.decodeFromString<VaultData>(text) }.getOrNull()
        }
        return (decoded ?: VaultData()).also { data = it }
    }

    private fun save(next: VaultData) {
        data = next
        prefs.edit().putString(KEY_DATA, box.seal(json.encodeToString(VaultData.serializer(), next))).apply()
        _version.value++
    }

    private fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(12)

    companion object {
        private const val KEY_DATA = "data"
        private const val KEYSTORE_ALIAS = "phoneuse_vault"

        fun last4(number: String): String = number.filter { it.isDigit() }.takeLast(4)

        /** A username as the board shows it: the first two characters, the rest hidden. */
        fun maskUser(user: String): String = when {
            user.isEmpty() -> ""
            user.length <= 2 -> user.first() + "•"
            else -> user.take(2) + "•".repeat((user.length - 2).coerceAtMost(6))
        }
    }
}
