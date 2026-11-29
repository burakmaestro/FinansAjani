package com.example.core.security

import java.security.MessageDigest

/**
 * Computes SHA-256 digests for import preview integrity, archive challenge validation,
 * and append-only audit log chaining.
 *
 * Security boundary notice:
 * - Provides local tamper-evidence, TOCTOU protection between preview and user confirmation,
 *   and single-use replay prevention inside the application boundary.
 * - Because SHA-256 is an unkeyed hash stored in a local SQLite database without a server
 *   authority, it does NOT protect against an attacker with root or direct filesystem/ADB
 *   access rewriting the entire SQLite file and recomputing the hash chain offline.
 */
object Sha256Hasher {
    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
        return buildString(bytes.size * 2) {
            for (b in bytes) {
                append(((b.toInt() ushr 4) and 0x0F).toString(16))
                append((b.toInt() and 0x0F).toString(16))
            }
        }
    }
}

object CanonicalSerializer {
    fun canonicalRecord(vararg pairs: Pair<String, Any?>): String =
        pairs.sortedBy { it.first }
            .joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
                "\"${escapeJson(k)}\":${formatValue(v)}"
            }

    fun canonicalList(items: List<String>): String =
        items.joinToString(prefix = "[", postfix = "]", separator = ",")

    private fun formatValue(value: Any?): String = when (value) {
        null -> "null"
        is Number, is Boolean -> value.toString()
        else -> "\"${escapeJson(value.toString())}\""
    }

    private fun escapeJson(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
}
