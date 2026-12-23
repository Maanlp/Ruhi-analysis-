package com.example.domain

/**
 * Pure-Kotlin selector deciding which authorized reference images are sent to Gemini.
 * Enforces explicit opt-in, prioritizes user-pinned primary face/body references,
 * and deduplicates by category before filling remaining slots up to [maxCount].
 */
data class ReferenceCandidate(
    val id: String,
    val modeTag: String,
    val category: String,
    val label: String,
    val localPath: String,
    val authorized: Boolean,
    val createdAtMs: Long
)

object ReferenceSelectionPlanner {
    val FACE_CATEGORIES = setOf("FRONT_FACE", "SIDE_PROFILE", "EXPRESSION_SET", "NEUTRAL_LIGHT")
    val BODY_CATEGORIES = setOf("FULL_BODY", "OUTFIT")

    fun selectReferences(
        candidates: List<ReferenceCandidate>,
        ruhiNoirMode: Boolean,
        optInEnabled: Boolean,
        pinnedPrimaryFaceRefId: String?,
        pinnedPrimaryBodyRefId: String?,
        maxCount: Int = 4
    ): List<ReferenceCandidate> {
        if (!optInEnabled || maxCount <= 0) return emptyList()
        val targetMode = if (ruhiNoirMode) "RUHI_NOIR" else "UNIVERSAL"
        val eligible = candidates
            .filter { it.modeTag == targetMode && it.authorized }
            .sortedByDescending { it.createdAtMs }
        if (eligible.isEmpty()) return emptyList()

        val selected = mutableListOf<ReferenceCandidate>()
        val usedIds = mutableSetOf<String>()
        val usedCategories = mutableSetOf<String>()

        fun tryAdd(ref: ReferenceCandidate?, dedupCategory: Boolean) {
            if (ref == null || selected.size >= maxCount) return
            if (ref.id in usedIds) return
            if (dedupCategory && ref.category in usedCategories) return
            selected.add(ref)
            usedIds.add(ref.id)
            usedCategories.add(ref.category)
        }

        // 1. Pinned primary face ref goes first
        if (!pinnedPrimaryFaceRefId.isNullOrBlank()) {
            tryAdd(eligible.firstOrNull { it.id == pinnedPrimaryFaceRefId }, dedupCategory = false)
        }
        // 2. Pinned primary body ref goes second
        if (!pinnedPrimaryBodyRefId.isNullOrBlank()) {
            tryAdd(eligible.firstOrNull { it.id == pinnedPrimaryBodyRefId }, dedupCategory = false)
        }
        // 3. One latest authorized ref per unique category (deduplicated)
        for (ref in eligible) {
            if (selected.size >= maxCount) break
            tryAdd(ref, dedupCategory = true)
        }
        return selected
    }
}
