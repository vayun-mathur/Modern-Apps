package com.vayunmathur.passwords.platform

import android.app.assist.AssistStructure
import android.service.autofill.FillContext
import android.view.autofill.AutofillId

/**
 * Extracts login form targets (`usernameId`, `passwordId`), current field values, and web
 * origin metadata (`webDomain`, `webScheme`) from Android Autofill [AssistStructure] trees.
 *
 * Inspects autofill hints, HTML attributes (`type`, `name`, `id`, `autocomplete`, `placeholder`,
 * `aria-label`, `inputmode`), native view metadata (`idEntry`, `hint`, `contentDescription`,
 * `inputType`), supports single-step and multi-step (username-only / password-only) forms,
 * falls back to an immediately preceding editable text input before a password field, excludes
 * search/OTP/newsletter/captcha fields, and disambiguates multi-form pages using focus context.
 */
class AutofillStructureParser private constructor(
    structures: Array<AssistStructure>,
) {
    constructor(contexts: List<FillContext>) : this(contexts.mapNotNull { it.structure }.toTypedArray())

    var usernameId: AutofillId? = null
        private set
    var passwordId: AutofillId? = null
        private set
    var usernameText: String? = null
        private set
    var passwordText: String? = null
        private set
    var webDomain: String? = null
        private set
    var webScheme: String? = null
        private set

    /** True when the parsed structure contains at least one fillable credential target. */
    val isLoginForm: Boolean
        get() = passwordId != null || usernameId != null

    private enum class FieldKind {
        PASSWORD,
        USERNAME,
        GENERIC_TEXT,
    }

    private data class Candidate(
        val autofillId: AutofillId,
        val text: String?,
        val kind: FieldKind,
        val isFocused: Boolean,
        val ancestors: List<AssistStructure.ViewNode>,
    )

    private data class FieldSignals(
        val hints: List<String>,
        val autocompleteTokens: List<String>,
        val htmlTag: String?,
        val htmlType: String?,
        val htmlName: String?,
        val htmlId: String?,
        val inputMode: String?,
        val inputType: Int,
        val rawLabels: List<String>,
    )

    init {
        val candidates = mutableListOf<Candidate>()
        var focusedAncestors: List<AssistStructure.ViewNode>? = null

        for (structure in structures) {
            for (i in 0 until structure.windowNodeCount) {
                val root = structure.getWindowNodeAt(i).rootViewNode ?: continue
                traverse(root, emptyList(), candidates) { ancestors ->
                    if (focusedAncestors == null) focusedAncestors = ancestors
                }
            }
        }

        val (userCandidate, passCandidate) = selectCredentials(candidates, focusedAncestors)
        usernameId = userCandidate?.autofillId
        usernameText = userCandidate?.text
        passwordId = passCandidate?.autofillId
        passwordText = passCandidate?.text
    }

    private fun traverse(
        node: AssistStructure.ViewNode,
        ancestors: List<AssistStructure.ViewNode>,
        candidates: MutableList<Candidate>,
        onFocused: (List<AssistStructure.ViewNode>) -> Unit,
    ) {
        captureOrigin(node)
        if (node.isFocused) {
            onFocused(ancestors)
        }
        classifyCandidate(node, ancestors)?.let { candidates += it }

        val childAncestors = ancestors + node
        for (i in 0 until node.childCount) {
            val child = node.getChildAt(i) ?: continue
            traverse(child, childAncestors, candidates, onFocused)
        }
    }

    private fun captureOrigin(node: AssistStructure.ViewNode) {
        val domain = node.webDomain
        if (webDomain == null && !domain.isNullOrBlank()) {
            webDomain = domain
        }
        val scheme = node.webScheme
        if (webScheme == null && !scheme.isNullOrBlank()) {
            webScheme = scheme
        }
    }

    private fun classifyCandidate(
        node: AssistStructure.ViewNode,
        ancestors: List<AssistStructure.ViewNode>,
    ): Candidate? {
        val id = node.autofillId ?: return null
        val signals = extractSignals(node)
        if (!isFillableInput(node, signals)) return null

        val kind = classifyFieldKind(signals) ?: return null
        val text = node.autofillValue?.textValue?.toString() ?: node.text?.toString()
        return Candidate(
            autofillId = id,
            text = text,
            kind = kind,
            isFocused = node.isFocused,
            ancestors = ancestors,
        )
    }

    private fun classifyFieldKind(signals: FieldSignals): FieldKind? =
        when {
            // Check password before username so names like `user_password` or `email_pass`
            // never masquerade as the username field.
            isPasswordField(signals) -> FieldKind.PASSWORD
            isExcludedNonCredential(signals) -> null
            isExplicitUsernameField(signals) -> FieldKind.USERNAME
            isGenericEditableTextInput(signals) -> FieldKind.GENERIC_TEXT
            else -> null
        }

    private fun extractSignals(node: AssistStructure.ViewNode): FieldSignals {
        val htmlInfo = node.htmlInfo
        val htmlTag = htmlInfo?.tag?.lowercase()
        val attrs = HashMap<String, String>()
        htmlInfo?.attributes?.forEach { pair ->
            val key = pair.first?.lowercase() ?: return@forEach
            val value = pair.second ?: return@forEach
            attrs[key] = value
        }
        val autocomplete =
            attrs["autocomplete"]
                ?.lowercase()
                ?.split(WHITESPACE_REGEX)
                ?.filter { it.isNotBlank() }
                ?: emptyList()
        val rawLabels =
            listOfNotNull(
                attrs["name"],
                attrs["id"],
                node.idEntry,
                attrs["placeholder"],
                attrs["aria-label"],
                node.hint,
                node.contentDescription?.toString(),
            ).filter { it.isNotBlank() }

        return FieldSignals(
            hints = node.autofillHints?.map { it.lowercase() } ?: emptyList(),
            autocompleteTokens = autocomplete,
            htmlTag = htmlTag,
            htmlType = attrs["type"]?.trim()?.lowercase(),
            htmlName = attrs["name"]?.trim(),
            htmlId = attrs["id"]?.trim(),
            inputMode = attrs["inputmode"]?.trim()?.lowercase(),
            inputType = node.inputType,
            rawLabels = rawLabels,
        )
    }

    private fun isFillableInput(
        node: AssistStructure.ViewNode,
        signals: FieldSignals,
    ): Boolean {
        if (signals.htmlTag != null) {
            return signals.htmlTag == "input" && signals.htmlType !in NON_FILLABLE_HTML_TYPES
        }
        return node.childCount == 0 || signals.hints.isNotEmpty() || signals.inputType != 0
    }

    private fun isPasswordField(signals: FieldSignals): Boolean {
        if (signals.hints.any { it.contains("password") }) return true
        if (signals.autocompleteTokens.any { it in PASSWORD_AUTOCOMPLETE_TOKENS }) return true
        if (signals.htmlType == "password") return true
        if (isPasswordInputType(signals.inputType)) return true
        return signals.rawLabels.any { matchesPasswordLabel(it) }
    }

    private fun hasExplicitUsernameHintOrAutocomplete(signals: FieldSignals): Boolean =
        signals.hints.any { it.contains("username") || it.contains("email") || it == "phone" } ||
            signals.autocompleteTokens.any { it in USERNAME_AUTOCOMPLETE_TOKENS }

    private fun isExcludedNonCredential(signals: FieldSignals): Boolean {
        if (signals.htmlType == "search") return true
        if (ONE_TIME_CODE_TOKEN in signals.autocompleteTokens) return true
        if (hasExplicitUsernameHintOrAutocomplete(signals)) return false
        val nameLower = signals.htmlName?.lowercase()
        val idLower = signals.htmlId?.lowercase()
        if (nameLower == "q" || idLower == "q") return true
        return signals.rawLabels.any { matchesNonCredentialLabel(it) }
    }

    private fun isExplicitUsernameField(signals: FieldSignals): Boolean {
        if (hasExplicitUsernameHintOrAutocomplete(signals)) return true
        if (signals.htmlType == "email" || isEmailInputType(signals.inputType)) return true
        return signals.rawLabels.any { matchesUsernameLabel(it) }
    }

    private fun isGenericEditableTextInput(signals: FieldSignals): Boolean {
        if (signals.htmlTag != null) {
            return signals.htmlType.isNullOrEmpty() || signals.htmlType in GENERIC_TEXT_HTML_TYPES
        }
        val inputClass = signals.inputType and INPUT_CLASS_MASK
        return signals.inputType == 0 || inputClass == INPUT_CLASS_TEXT || inputClass == INPUT_CLASS_PHONE
    }

    private fun selectCredentials(
        candidates: List<Candidate>,
        focusedAncestors: List<AssistStructure.ViewNode>?,
    ): Pair<Candidate?, Candidate?> {
        if (candidates.isEmpty()) return null to null
        val focusedCandidate = candidates.firstOrNull { it.isFocused }
        val chain = focusedCandidate?.ancestors ?: focusedAncestors
        if (!chain.isNullOrEmpty()) {
            selectWithinFocusedScope(candidates, chain)?.let { return it }
        }
        return resolveFromScope(candidates)
    }

    private fun selectWithinFocusedScope(
        candidates: List<Candidate>,
        chain: List<AssistStructure.ViewNode>,
    ): Pair<Candidate?, Candidate?>? {
        val formAncestor =
            chain.asReversed().firstOrNull {
                it.htmlInfo?.tag.equals("form", ignoreCase = true)
            }
        if (formAncestor != null) {
            val resolved = resolveFromScope(candidates.filter { formAncestor in it.ancestors })
            if (resolved.first != null || resolved.second != null) return resolved
        }

        val nonRootAncestors = chain.drop(1).asReversed()
        for (ancestor in nonRootAncestors) {
            val resolved = resolveFromScope(candidates.filter { ancestor in it.ancestors })
            if (resolved.first != null && resolved.second != null) return resolved
        }
        for (ancestor in nonRootAncestors) {
            val resolved = resolveFromScope(candidates.filter { ancestor in it.ancestors })
            if (resolved.first != null || resolved.second != null) return resolved
        }
        return null
    }

    private fun resolveFromScope(scope: List<Candidate>): Pair<Candidate?, Candidate?> {
        val password =
            scope.firstOrNull { it.kind == FieldKind.PASSWORD && it.isFocused }
                ?: scope.firstOrNull { it.kind == FieldKind.PASSWORD }
        if (password != null) {
            val pwIndex = scope.indexOf(password)
            val before = scope.subList(0, pwIndex)
            val after = scope.subList(pwIndex + 1, scope.size)
            val username =
                before.lastOrNull { it.kind == FieldKind.USERNAME }
                    ?: after.firstOrNull { it.kind == FieldKind.USERNAME }
                    ?: before.lastOrNull { it.kind == FieldKind.GENERIC_TEXT }
            return username to password
        }
        val username =
            scope.firstOrNull { it.kind == FieldKind.USERNAME && it.isFocused }
                ?: scope.firstOrNull { it.kind == FieldKind.USERNAME }
        return username to null
    }

    private fun matchesPasswordLabel(raw: String): Boolean {
        val lower = raw.lowercase()
        if (PASSWORD_SUBSTRINGS.any { lower.contains(it) }) return true
        return tokenize(raw).any { it in PASSWORD_TOKENS }
    }

    private fun matchesUsernameLabel(raw: String): Boolean {
        val lower = raw.lowercase()
        if (USERNAME_SUBSTRINGS.any { lower.contains(it) }) return true
        return tokenize(raw).any { it in USERNAME_TOKENS }
    }

    private fun matchesNonCredentialLabel(raw: String): Boolean {
        val lower = raw.lowercase()
        if (NON_CREDENTIAL_SUBSTRINGS.any { lower.contains(it) }) return true
        return tokenize(raw).any { it in NON_CREDENTIAL_TOKENS }
    }

    private fun tokenize(value: String): List<String> =
        value
            .replace(CAMEL_LOWER_UPPER_REGEX, "$1 $2")
            .replace(CAMEL_ACRONYM_REGEX, "$1 $2")
            .lowercase()
            .split(NON_ALNUM_REGEX)
            .map { it.trimEnd { ch -> ch.isDigit() } }
            .filter { it.isNotEmpty() }

    private fun isPasswordInputType(inputType: Int): Boolean =
        when (inputType and INPUT_TYPE_MASK) {
            INPUT_TYPE_TEXT_PASSWORD,
            INPUT_TYPE_TEXT_VISIBLE_PASSWORD,
            INPUT_TYPE_TEXT_WEB_PASSWORD,
            INPUT_TYPE_NUMBER_PASSWORD,
            -> true
            else -> false
        }

    private fun isEmailInputType(inputType: Int): Boolean =
        when (inputType and INPUT_TYPE_MASK) {
            INPUT_TYPE_TEXT_EMAIL_ADDRESS,
            INPUT_TYPE_TEXT_WEB_EMAIL_ADDRESS,
            -> true
            else -> false
        }

    /** Factories and classification constants for [AutofillStructureParser]. */
    companion object {
        private const val INPUT_TYPE_MASK = 0xFFF
        private const val INPUT_CLASS_MASK = 0xF
        private const val INPUT_CLASS_TEXT = 0x1
        private const val INPUT_CLASS_PHONE = 0x3

        private const val INPUT_TYPE_TEXT_EMAIL_ADDRESS = 0x21
        private const val INPUT_TYPE_TEXT_PASSWORD = 0x81
        private const val INPUT_TYPE_TEXT_VISIBLE_PASSWORD = 0x91
        private const val INPUT_TYPE_TEXT_WEB_EMAIL_ADDRESS = 0xD1
        private const val INPUT_TYPE_TEXT_WEB_PASSWORD = 0xE1
        private const val INPUT_TYPE_NUMBER_PASSWORD = 0x12

        private const val ONE_TIME_CODE_TOKEN = "one-time-code"

        private val WHITESPACE_REGEX = Regex("\\s+")
        private val CAMEL_LOWER_UPPER_REGEX = Regex("([a-z])([A-Z])")
        private val CAMEL_ACRONYM_REGEX = Regex("([A-Z]+)([A-Z][a-z])")
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

        private val NON_FILLABLE_HTML_TYPES =
            setOf(
                "hidden",
                "submit",
                "button",
                "checkbox",
                "radio",
                "file",
                "image",
                "reset",
                "range",
                "color",
                "date",
                "time",
                "month",
                "week",
            )
        private val GENERIC_TEXT_HTML_TYPES = setOf("text", "email", "tel")

        private val PASSWORD_AUTOCOMPLETE_TOKENS = setOf("current-password", "new-password", "password")
        private val USERNAME_AUTOCOMPLETE_TOKENS = setOf("username", "email", "tel")

        private val PASSWORD_SUBSTRINGS = listOf("password", "passwd", "passcode", "pwd")
        private val PASSWORD_TOKENS = setOf("pass", "pw", "pin")

        private val USERNAME_SUBSTRINGS =
            listOf(
                "username",
                "user_name",
                "userid",
                "user_id",
                "userlogin",
                "email",
                "e-mail",
                "loginfmt",
                "identifier",
                "session_key",
                "wpname",
                "account_name",
                "member_id",
                "login_field",
            )
        private val USERNAME_TOKENS =
            setOf(
                "user",
                "mail",
                "login",
                "acct",
                "account",
                "handle",
                "member",
                "uname",
                "uid",
            )

        private val NON_CREDENTIAL_SUBSTRINGS =
            listOf(
                "search",
                "captcha",
                "newsletter",
                "subscribe",
                "unsubscribe",
                "coupon",
                "promo",
                "voucher",
                "verification",
                "one-time",
                "totp",
            )
        private val NON_CREDENTIAL_TOKENS =
            setOf(
                "query",
                "otp",
                "mfa",
                "2fa",
                "verify",
                "comment",
                "feedback",
                "subject",
                "message",
            )

        /** Parses a standalone [AssistStructure] (e.g. from `AutofillManager.EXTRA_ASSIST_STRUCTURE`). */
        fun fromStructure(structure: AssistStructure): AutofillStructureParser =
            AutofillStructureParser(arrayOf(structure))
    }
}
