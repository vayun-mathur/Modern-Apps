package com.vayunmathur.contacts.domain

/** Lightweight summary of a provider contact used by [AccountPolicy] deduplication. */
data class ProviderContactSummary(
    val contactId: Long,
    val accountName: String?,
    val accountType: String?,
    val displayName: String,
    val primaryPhone: String,
)

/** Validation outcome for renaming a local contacts account. */
enum class AccountRenameGuard {
    ALLOW,
    UNCHANGED,
    NOT_LOCAL,
    BLANK,
    COLLISION,
}

/** Input fields for [AccountPolicy.validateLocalRename]. */
data class LocalRenameRequest(
    val accountName: String,
    val accountType: String,
    val trimmedNewName: String,
    val isLocalType: Boolean,
    val isDefaultLocal: Boolean,
    val existingAccounts: List<Pair<String, String>>,
)

/** Input fields for [AccountPolicy.defaultImportAccount]. */
data class DefaultImportAccountRequest(
    val accounts: List<Pair<String, String>>,
    val lastSelected: Pair<String, String>?,
    val isMessengerType: (String?) -> Boolean,
    val isSimAccount: (String, String) -> Boolean,
    val isRestricted: (String, String) -> Boolean,
    val cloudFallback: Pair<String, String>?,
)

/** Formatting inputs for resolving a human-readable storage account label. */
data class AccountDisplayConfig(
    val accountLabels: Map<String, String> = emptyMap(),
    val authenticatorLabels: Map<String, String> = emptyMap(),
    val onDeviceLabel: String,
    val simFallbackLabel: String,
    val localAccountType: String,
    val simAccountType: String,
    val formatWithType: (name: String, typeLabel: String) -> String,
)

/**
 * Pure policies for account key encoding, hidden-account matching, local-account rename
 * validation, default new-contact account selection, and deduplicating Android's
 * ContactsProvider-mirrored SIM accounts against direct SIM/eSIM ADN records.
 */
object AccountPolicy {
    /** Percent-encodes one account key component (`%` first, then `|` and `,`). */
    fun encodeComponent(raw: String): String = raw.replace("%", "%25").replace("|", "%7C").replace(",", "%2C")

    /** Reverses [encodeComponent]. */
    fun decodeComponent(encoded: String): String =
        encoded
            .replace("%7C", "|", ignoreCase = true)
            .replace("%2C", ",", ignoreCase = true)
            .replace("%25", "%")

    /** Encodes a saved extra account entry as `name|type`. */
    fun encodeExtraAccount(
        name: String,
        type: String,
    ): String = "${encodeComponent(name)}|${encodeComponent(type)}"

    /** Encodes a hidden-account visibility key as `type|name`. */
    fun encodeHiddenKey(
        type: String,
        name: String,
    ): String = "${encodeComponent(type)}|${encodeComponent(name)}"

    /** Raw unencoded `type|name` key used by UI label maps and legacy hidden sets. */
    fun rawKey(
        type: String?,
        name: String?,
    ): String = "${type.orEmpty()}|${name.orEmpty()}"

    /** Decodes a clean encoded `name|type` entry, or null if malformed/legacy. */
    fun decodeExtraAccountClean(entry: String): Pair<String, String>? {
        if (entry.count { it == '|' } != 1) return null
        val rawName = entry.substringBefore("|")
        val rawType = entry.substringAfter("|")
        if (rawName.isEmpty()) return null
        val name = decodeComponent(rawName)
        val type = decodeComponent(rawType)
        if (encodeExtraAccount(name, type) != entry) return null
        return name to type
    }

    /** Decodes a clean encoded `type|name` hidden key, or null if malformed/legacy. */
    fun decodeHiddenKeyClean(entry: String): Pair<String, String>? {
        if (entry.count { it == '|' } != 1) return null
        val rawType = entry.substringBefore("|")
        val rawName = entry.substringAfter("|")
        if (rawType.isEmpty() && rawName.isEmpty()) return null
        val type = decodeComponent(rawType)
        val name = decodeComponent(rawName)
        if (encodeHiddenKey(type, name) != entry) return null
        return type to name
    }

    /**
     * True when ([accountType], [accountName]) is hidden by [hiddenKeys], supporting
     * separator-safe encoded keys, raw `type|name` keys, and legacy name-only keys.
     */
    fun isAccountHidden(
        accountType: String?,
        accountName: String?,
        hiddenKeys: Set<String>,
    ): Boolean {
        val raw = rawKey(accountType, accountName)
        val encoded = encodeHiddenKey(accountType.orEmpty(), accountName.orEmpty())
        return raw in hiddenKeys || encoded in hiddenKeys || accountName in hiddenKeys
    }

    /**
     * Validates renaming a local contacts account according to [request].
     */
    fun validateLocalRename(request: LocalRenameRequest): AccountRenameGuard {
        if (!request.isLocalType || request.isDefaultLocal) return AccountRenameGuard.NOT_LOCAL
        if (request.trimmedNewName.isEmpty()) return AccountRenameGuard.BLANK
        if (request.trimmedNewName == request.accountName) return AccountRenameGuard.UNCHANGED
        val collides =
            request.existingAccounts.any { (existingName, existingType) ->
                existingType == request.accountType &&
                    existingName.equals(request.trimmedNewName, ignoreCase = true) &&
                    existingName != request.accountName
            }
        return if (collides) AccountRenameGuard.COLLISION else AccountRenameGuard.ALLOW
    }

    /**
     * Selects the initial `(name, type)` for a new contact draft: last picked non-SIM
     * account, falling back to on-device if it was a messenger account, a SIM/eSIM
     * account, or is no longer available, or to [cloudFallback] when the system
     * cloud-default restriction blocks the candidate.
     *
     * Never defaults new contacts to a SIM/eSIM account so limited `EF_ADN` storage
     * cannot silently fill up.
     */
    @Suppress("LongParameterList")
    fun defaultNewContactAccount(
        lastSelected: Pair<String, String>?,
        isMessengerType: (String?) -> Boolean,
        isRestricted: (String, String) -> Boolean,
        cloudFallback: Pair<String, String>?,
        isAvailable: (String, String) -> Boolean = { _, _ -> true },
        isSimAccount: (String, String) -> Boolean = { _, _ -> false },
    ): Pair<String, String> {
        val rawLast = lastSelected ?: ("" to "")
        val candidate =
            if (isMessengerType(rawLast.second) ||
                isSimAccount(rawLast.first, rawLast.second) ||
                !isAvailable(rawLast.first, rawLast.second)
            ) {
                "" to ""
            } else {
                rawLast
            }
        if (cloudFallback != null && isRestricted(candidate.first, candidate.second)) {
            return cloudFallback
        }
        return candidate
    }

    /**
     * Picks the initial `(name, type)` destination for a vCard import.
     *
     * Never auto-selects a SIM/eSIM account (neither the app's virtual SIM type nor
     * provider-registered SIM accounts) so bulk vCard imports cannot fill up `EF_ADN`
     * SIM card storage. Preference order: cloud fallback -> eligible last-selected
     * account -> On-Device -> first eligible non-SIM account.
     */
    fun defaultImportAccount(request: DefaultImportAccountRequest): Pair<String, String>? {
        fun isEligible(acc: Pair<String, String>): Boolean =
            !request.isMessengerType(acc.second) &&
                !request.isSimAccount(acc.first, acc.second) &&
                !request.isRestricted(acc.first, acc.second)

        val cloud = request.cloudFallback
        if (cloud != null && isEligible(cloud)) return cloud
        val last = request.lastSelected
        if (last != null && last in request.accounts && isEligible(last)) return last
        val onDevice = "" to ""
        if (isEligible(onDevice)) return onDevice
        return request.accounts.firstOrNull(::isEligible)
    }

    /**
     * Returns the IDs of ContactsProvider-mirrored SIM raw contacts that are already
     * represented by direct SIM/eSIM ADN records on the same slot, preventing duplicate
     * entries on Android builds where ContactsProvider mirrors `EF_ADN` into `RawContacts`.
     *
     * Uses 1-to-1 multiset matching on normalized `(name, phoneDigits)` per slot so
     * intentional duplicate SIM rows remain distinct, and preserves provider SIM contacts
     * whenever direct SIM reads return no matching entry for that slot.
     */
    fun suppressedMirroredProviderSimContactIds(
        providerContacts: List<ProviderContactSummary>,
        directSimRecords: List<SimRecord>,
        providerSimAccounts: List<ProviderSimAccount>,
        simProfiles: List<SimProfile>,
    ): Set<Long> {
        if (providerSimAccounts.isEmpty() || directSimRecords.isEmpty()) return emptySet()
        val providerSimByKey = providerSimAccounts.associateBy { rawKey(it.type, it.name) }
        val directBySlot = buildDirectSlotBuckets(directSimRecords, simProfiles)

        val suppressed = mutableSetOf<Long>()
        for (contact in providerContacts) {
            val simAccount = providerSimByKey[rawKey(contact.accountType, contact.accountName)] ?: continue
            val bucket = resolveMirrorBucket(directBySlot, simAccount.simSlotIndex) ?: continue
            val sig = mirrorSignature(contact.displayName, contact.primaryPhone)
            val count = bucket[sig] ?: 0
            if (count > 0) {
                bucket[sig] = count - 1
                suppressed += contact.contactId
            }
        }
        return suppressed
    }

    private fun buildDirectSlotBuckets(
        directSimRecords: List<SimRecord>,
        simProfiles: List<SimProfile>,
    ): Map<Int, MutableMap<Pair<String, String>, Int>> {
        val subIdToSlot = simProfiles.filter { it.slotIndex >= 0 }.associate { it.subscriptionId to it.slotIndex }
        val directBySlot = mutableMapOf<Int, MutableMap<Pair<String, String>, Int>>()
        for (record in directSimRecords) {
            val slot =
                if (record.subscriptionId == null) {
                    UNKNOWN_SLOT
                } else {
                    subIdToSlot[record.subscriptionId] ?: continue
                }
            val sig = mirrorSignature(record.name, record.number)
            val bucket = directBySlot.getOrPut(slot) { mutableMapOf() }
            bucket[sig] = bucket.getOrDefault(sig, 0) + 1
        }
        return directBySlot
    }

    private fun resolveMirrorBucket(
        directBySlot: Map<Int, MutableMap<Pair<String, String>, Int>>,
        simSlotIndex: Int,
    ): MutableMap<Pair<String, String>, Int>? {
        val slotBucket = if (simSlotIndex >= 0) directBySlot[simSlotIndex] else null
        return slotBucket ?: directBySlot[UNKNOWN_SLOT]
    }

    /**
     * Returns provider SIM accounts `(name, type)` whose slot is already represented by a
     * writable direct [SimProfile] and that carry no remaining visible provider contacts.
     */
    fun redundantProviderSimAccounts(
        providerSimAccounts: List<ProviderSimAccount>,
        simProfiles: List<SimProfile>,
        remainingProviderContacts: List<ProviderContactSummary>,
    ): Set<Pair<String, String>> {
        if (providerSimAccounts.isEmpty() || simProfiles.isEmpty()) return emptySet()
        val writableSlots =
            simProfiles
                .filter { it.supportsWritablePhonebook && it.slotIndex >= 0 }
                .mapTo(mutableSetOf()) { it.slotIndex }
        val activeProviderKeys =
            remainingProviderContacts
                .mapTo(mutableSetOf()) { rawKey(it.accountType, it.accountName) }
        return providerSimAccounts
            .filter { acc ->
                acc.simSlotIndex >= 0 &&
                    acc.simSlotIndex in writableSlots &&
                    rawKey(acc.type, acc.name) !in activeProviderKeys
            }.mapTo(mutableSetOf()) { it.name to it.type }
    }

    private fun mirrorSignature(
        name: String,
        phone: String,
    ): Pair<String, String> {
        val normalizedPhone = SimIdentity.normalizePhoneDigits(phone)
        val trimmedName = name.trim()
        val normalizedName =
            if (trimmedName.isEmpty() || isPhoneOnlyDisplayName(trimmedName, normalizedPhone)) {
                ""
            } else {
                trimmedName.lowercase()
            }
        return normalizedName to normalizedPhone
    }

    private fun isPhoneOnlyDisplayName(
        trimmedName: String,
        normalizedPhone: String,
    ): Boolean =
        normalizedPhone.isNotEmpty() &&
            trimmedName.none { it.isLetter() } &&
            SimIdentity.normalizePhoneDigits(trimmedName) == normalizedPhone

    /**
     * Resolves a provider [accountType] identifier to a human-readable label, preferring
     * system authenticator labels from [config], then well-known sync providers, then raw type.
     */
    fun friendlyAccountTypeLabel(
        accountType: String,
        config: AccountDisplayConfig,
    ): String {
        val trimmed = accountType.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed == config.localAccountType) return config.onDeviceLabel
        config.authenticatorLabels[trimmed]
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }
        return knownProviderLabel(trimmed) ?: trimmed
    }

    /**
     * Formats a single contact's ([accountName], [accountType]) for display on the contact
     * details screen, reusing [config].accountLabels (such as SIM/eSIM profile labels) first
     * and falling back cleanly for empty, local, SIM, and synced accounts.
     */
    fun formatAccountLabel(
        accountName: String?,
        accountType: String?,
        config: AccountDisplayConfig,
    ): String {
        val name = accountName.orEmpty().trim()
        val type = accountType.orEmpty().trim()
        val mapped =
            config.accountLabels[rawKey(type, name)]?.trim()?.takeIf { it.isNotEmpty() }
                ?: config.accountLabels[rawKey(accountType, accountName)]?.trim()?.takeIf { it.isNotEmpty() }
        if (mapped != null) return mapped
        return when {
            type == config.simAccountType -> formatSimFallback(name, config.simFallbackLabel)
            name.isEmpty() && type.isEmpty() -> config.onDeviceLabel
            type == config.localAccountType -> formatLocalAccount(name, config)
            type.isEmpty() -> name
            else -> formatExternalAccount(name, type, config)
        }
    }

    /**
     * Formats one or more raw-contact `(accountName, accountType)` entries into a deduplicated,
     * comma-separated summary, filtering out hidden messenger accounts and falling back to
     * [AccountDisplayConfig.onDeviceLabel] when none remain.
     */
    fun formatAccountsSummary(
        accounts: List<Pair<String?, String?>>,
        config: AccountDisplayConfig,
        isMessengerType: (String?) -> Boolean = { false },
    ): String {
        val labels =
            accounts
                .filterNot { (_, type) -> isMessengerType(type) }
                .map { (name, type) -> formatAccountLabel(name, type, config) }
                .filter { it.isNotBlank() }
                .distinct()
        return if (labels.isEmpty()) config.onDeviceLabel else labels.joinToString(", ")
    }

    private fun formatSimFallback(
        name: String,
        simFallbackLabel: String,
    ): String = if (name.isEmpty() || name.all { it.isDigit() }) simFallbackLabel else name

    private fun formatLocalAccount(
        name: String,
        config: AccountDisplayConfig,
    ): String =
        when {
            name.isEmpty() -> config.onDeviceLabel
            name.equals(config.onDeviceLabel, ignoreCase = true) -> config.onDeviceLabel
            else -> config.formatWithType(name, config.onDeviceLabel)
        }

    private fun formatExternalAccount(
        name: String,
        type: String,
        config: AccountDisplayConfig,
    ): String {
        val typeLabel = friendlyAccountTypeLabel(type, config)
        return when {
            name.isEmpty() -> typeLabel
            name.equals(typeLabel, ignoreCase = true) -> name
            name.endsWith("($typeLabel)", ignoreCase = true) -> name
            else -> config.formatWithType(name, typeLabel)
        }
    }

    private fun knownProviderLabel(accountType: String): String? =
        when {
            accountType.equals("com.google", ignoreCase = true) -> "Google"
            accountType.contains("davdroid", ignoreCase = true) -> "DAVx5"
            accountType.contains("nextcloud", ignoreCase = true) -> "Nextcloud"
            accountType.contains("etesync", ignoreCase = true) -> "EteSync"
            accountType.contains("carddav", ignoreCase = true) -> "CardDAV"
            accountType.contains("exchange", ignoreCase = true) -> "Exchange"
            accountType.contains("outlook", ignoreCase = true) -> "Outlook"
            accountType.equals("com.osp.app.signin", ignoreCase = true) -> "Samsung"
            accountType.startsWith("com.vayunmathur.everysync", ignoreCase = true) -> "EverySync"
            else -> null
        }

    private const val UNKNOWN_SLOT = Int.MIN_VALUE
}
