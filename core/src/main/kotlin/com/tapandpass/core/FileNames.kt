package com.tapandpass.core

/** Names come from the other phone: they must never be able to escape the downloads folder. */
object FileNames {
    private const val MAX = 120
    private const val FORBIDDEN = ":*?\"<>|"

    fun sanitize(raw: String): String {
        val clean = raw.substringAfterLast('/').substringAfterLast('\\')
            // FORMAT includes the characters that reverse text to disguise extensions.
            .filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
            .map { if (it in FORBIDDEN) '_' else it }.joinToString("")
            .trim(' ', '.')
        if (clean.isEmpty()) return "file"
        if (clean.length <= MAX) return clean
        val extension = clean.substringAfterLast('.', "").takeIf { it.length in 1..12 }?.let { ".$it" } ?: ""
        val base = clean.take(MAX - extension.length)
        return (if (base.last().isHighSurrogate()) base.dropLast(1) else base) + extension
    }
}
