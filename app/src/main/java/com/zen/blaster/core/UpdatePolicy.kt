package com.zen.blaster.core

/** The official regular and Stealth builds share a signing certificate. */
internal object UpdatePolicy {
    const val GATE_SHA256 = "029b439d57e8d2b58d57a15b828b8792b510ef0d6458d433fa3ef26d5bccabb2"

    fun incompatible(source: String, fingerprint: String?): Boolean =
        source.trim().trimEnd('/') == Prefs.DEFAULT_UPDATE_URL &&
            fingerprint != null && !fingerprint.equals(GATE_SHA256, ignoreCase = true)

    fun offer(installed: Int, available: Int, url: String, incompatible: Boolean): Boolean =
        !incompatible && installed > 0 && available > installed && url.isNotBlank()
}
