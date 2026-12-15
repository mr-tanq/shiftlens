package com.shiftlens.service

import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager

/**
 * Decides which apps and screens are never read: keyboards, system UI, banking, payments,
 * password managers, plus anything the user excluded.
 */
class SensitiveGuard(private val context: Context) {
    private var imePackages: Set<String> = emptySet()
    private var imeLoadedAt = 0L

    fun isIme(pkg: String): Boolean {
        val now = System.currentTimeMillis()
        if (now - imeLoadedAt > 60_000) {
            imeLoadedAt = now
            imePackages = runCatching {
                val imm = context.getSystemService(InputMethodManager::class.java)
                imm.enabledInputMethodList.map { it.packageName }.toSet()
            }.getOrDefault(emptySet())
        }
        return pkg in imePackages || IME_HINTS.any { pkg.contains(it) }
    }

    fun isBlockedPackage(pkg: String, userExcluded: Set<String>): Boolean {
        if (pkg == context.packageName) return true
        if (pkg in userExcluded) return true
        if (pkg in SYSTEM_BLOCKED) return true
        if (isIme(pkg)) return true
        val p = pkg.lowercase()
        return SENSITIVE_PACKAGES.any { p == it || p.startsWith("$it.") } || SENSITIVE_KEYWORDS.any { p.contains(it) }
    }

    companion object {
        private val IME_HINTS = listOf("inputmethod", "honeyboard", ".keyboard", "swiftkey", "gboard")

        val SYSTEM_BLOCKED = setOf(
            "com.android.systemui",
            "com.android.settings",
            "com.samsung.android.settings",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.samsung.android.biometrics.app.setting",
            "com.android.keychain",
            "com.google.android.gms",
        )

        private val SENSITIVE_PACKAGES = listOf(
            "com.google.android.apps.walletnfcrel",
            "com.google.android.apps.nbu.paisa.user",
            "com.samsung.android.spay",
            "com.samsung.android.samsungpass",
            "com.samsung.android.authfw",
            "com.paypal.android.p2pmobile",
            "com.revolut.revolut",
            "com.bunq.android",
            "com.ing.mobile",
            "nl.rabomobiel",
            "com.abnamro.nl.mobile.payments",
            "de.number26.android",
            "com.transferwise.android",
            "com.x8bit.bitwarden",
            "com.agilebits.onepassword",
            "com.lastpass.lpandroid",
            "com.dashlane",
            "com.google.android.apps.authenticator2",
            "com.azure.authenticator",
            "com.authy.authy",
            "com.klarna.android",
            "com.tikkie.app",
        )

        private val SENSITIVE_KEYWORDS = listOf(
            "bank", "banking", "wallet", "paypal", "payment", ".pay.", "pay.android", "authenticator",
            "password", "passwords", "keepass", "vault", "winbank", "piraeus", "eurobank", "alphabank", "nbg.",
            "crypto", "coinbase", "binance",
        )

        private val PAYMENT_WORDS = listOf(
            "card number", "cardnumber", "credit card", "debit card", "cvv", "cvc", "csc", "security code",
            "expiry", "expiration", "kaartnummer", "kartennummer", "kreditkarte", "numero de carte",
            "numero de tarjeta", "tarjeta de credito", "αριθμοσ καρτασ", "κωδικοσ ασφαλειασ", "iban",
            "password", "wachtwoord", "passwort", "mot de passe", "contrasena", "κωδικοσ προσβασησ", "pin",
        )

        /** True when an input field looks like part of a payment or login form. */
        fun looksSensitiveField(node: AccessibilityNodeInfo): Boolean {
            if (node.isPassword) return true
            val parts = listOfNotNull(node.hintText, node.text, node.contentDescription, node.paneTitle)
            if (parts.isEmpty()) return false
            val joined = com.shiftlens.core.DateDetector.normalize(parts.joinToString(" ")).take(400)
            val words = joined.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
            val spaced = " " + words.joinToString(" ") + " "
            return PAYMENT_WORDS.any { spaced.contains(" $it ") }
        }
    }
}
