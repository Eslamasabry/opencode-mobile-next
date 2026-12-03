package io.github.eslamasabry.oc.core.common

/**
 * Gives each row a distinct key in input order. The first occurrence keeps its key.
 * Later occurrences skip suffixes that already belong to another input key.
 */
public fun disambiguateKeys(keys: List<String>): List<String> {
    val originals = keys.toHashSet()
    if (originals.size == keys.size) return keys

    val occurrences = mutableMapOf<String, Int>()
    return keys.map { key ->
        var occurrence = (occurrences[key] ?: 0) + 1
        var unique = key
        if (occurrence > 1) {
            unique = "$key#$occurrence"
            while (unique in originals) {
                occurrence++
                unique = "$key#$occurrence"
            }
        }
        occurrences[key] = occurrence
        unique
    }
}
