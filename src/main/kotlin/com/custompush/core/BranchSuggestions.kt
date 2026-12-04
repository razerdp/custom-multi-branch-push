package com.custompush.core

/**
 * Pure branch suggestion helpers used by the target-branch combo.
 *
 * Remote and local branch lists are merged and deduplicated; the filter is a
 * case-insensitive substring match with prefix matches first, so typing
 * "hot" or "form" finds `hotfix`/`formal` among hundreds of branches.
 */
object BranchSuggestions {
    fun merge(remote: Collection<String>, local: Collection<String>, fallback: String): List<String> {
        val all = LinkedHashSet<String>()
        remote.forEach { if (it.isNotBlank()) all.add(it.trim()) }
        local.forEach { if (it.isNotBlank()) all.add(it.trim()) }
        if (fallback.isNotBlank()) all.add(fallback.trim())
        return all.filter { it.isNotEmpty() && it != "HEAD" && !it.endsWith("/HEAD") }.sorted()
    }

    fun filter(all: List<String>, query: String): List<String> {
        val text = query.trim()
        if (text.isEmpty()) return all
        return all.filter { it.contains(text, ignoreCase = true) }
            .sortedWith(
                compareBy<String> { !it.startsWith(text, ignoreCase = true) }
                    .thenBy { it.length }
                    .thenBy { it },
            )
    }
}
