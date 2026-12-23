package com.example.media

import com.example.domain.ExtractedFrame
import com.example.domain.TemporalFrameSample
import kotlin.math.abs

/**
 * Represents a measured cut boundary and the inspected sample immediately before/after it.
 */
data class CutBoundaryPair(
    val cutIndex: Int,
    val cutTimestampMs: Long,
    val beforeDecodedIndex: Int?,
    val beforeTimestampMs: Long?,
    val afterDecodedIndex: Int,
    val afterTimestampMs: Long,
    val includedInGemini: Boolean,
    val beforeFrameAvailable: Boolean,
    val afterFrameAvailable: Boolean,
    val retrievalNote: String
)

/**
 * Deterministic, timeline-balanced frame selection plan for thumbnail persistence and Gemini submission.
 */
data class FrameSelectionPlan(
    val selectedSampleIndices: List<Int>,
    val selectedDecodedIndices: List<Int>,
    val selectedTimestampsMs: List<Long>,
    val cutPairs: List<CutBoundaryPair>,
    val uncoveredCutTimestampsMs: List<Long>,
    val totalCutCount: Int,
    val selectionNote: String
)

/**
 * Pure Kotlin, JVM-testable planner that selects representative frames across the full clip timeline.
 *
 * Priorities:
 * 1. First and last usable samples (start/end bounds).
 * 2. Complete before/after boundary pairs for every detected cut (evenly distributed across the
 *    timeline when cut pairs exceed the remaining budget; uncovered cuts are explicitly reported).
 * 3. High-signal non-cut anomalies (black frames, exposure jumps, flicker spikes, blur, frozen)
 *    spread across the timeline so one burst cannot starve other sections.
 * 4. Modest opening-hook coverage (at most 2 samples inside 0..3000ms) so the first 3 seconds
 *    never starve later scenes.
 * 5. Greedy largest-gap midpoint coverage across the entire clip duration.
 */
object FrameSelectionPlanner {

    private data class Entry(
        val originalPos: Int,
        val decodedIndex: Int,
        val timestampMs: Long,
        val isSceneChange: Boolean,
        val isHighAnomaly: Boolean,
        val isSoftAnomaly: Boolean
    )

    fun planSelection(
        samples: List<TemporalFrameSample>,
        cap: Int,
        explicitCutDecodedIndices: Set<Int> = emptySet()
    ): FrameSelectionPlan {
        if (samples.isEmpty() || cap <= 0) {
            return FrameSelectionPlan(
                selectedSampleIndices = emptyList(),
                selectedDecodedIndices = emptyList(),
                selectedTimestampsMs = emptyList(),
                cutPairs = emptyList(),
                uncoveredCutTimestampsMs = emptyList(),
                totalCutCount = 0,
                selectionNote = if (cap <= 0) "Selection cap is 0." else "No inspected frames available."
            )
        }

        val entries = samples.mapIndexed { pos, s ->
            val isCut = s.isSceneChange || s.decodedIndex in explicitCutDecodedIndices
            Entry(
                originalPos = pos,
                decodedIndex = s.decodedIndex,
                timestampMs = s.timestampMs.coerceAtLeast(0L),
                isSceneChange = isCut,
                isHighAnomaly = s.isBlackFrame || s.isExposureJump || s.flickerDelta > 14f,
                isSoftAnomaly = s.isBlurryFrame || s.isFrozenFrame || s.isDuplicateFrame
            )
        }
        return planEntries(entries, cap)
    }

    fun planForFrames(
        frames: List<ExtractedFrame>,
        cap: Int,
        measuredCutTimestampsMs: List<Long> = emptyList()
    ): FrameSelectionPlan {
        if (frames.isEmpty() || cap <= 0) {
            return FrameSelectionPlan(
                selectedSampleIndices = emptyList(),
                selectedDecodedIndices = emptyList(),
                selectedTimestampsMs = emptyList(),
                cutPairs = emptyList(),
                uncoveredCutTimestampsMs = emptyList(),
                totalCutCount = measuredCutTimestampsMs.distinct().size,
                selectionNote = if (cap <= 0) "Selection cap is 0." else "No extracted frames available."
            )
        }

        // Map any externally measured cut timestamps onto the nearest extracted frame at or after the cut
        val matchedCutPositions = mutableSetOf<Int>()
        if (measuredCutTimestampsMs.isNotEmpty()) {
            val sortedFrames = frames.indices.sortedWith(
                compareBy<Int>({ frames[it].timestampMs }, { frames[it].decodedFrameIndex })
            )
            for (cutTs in measuredCutTimestampsMs.distinct().sorted()) {
                val atOrAfter = sortedFrames.firstOrNull { frames[it].timestampMs >= cutTs }
                val chosen = atOrAfter ?: sortedFrames.minByOrNull { abs(frames[it].timestampMs - cutTs) }
                if (chosen != null && abs(frames[chosen].timestampMs - cutTs) <= 1000L) {
                    matchedCutPositions.add(chosen)
                }
            }
        }

        val entries = frames.mapIndexed { pos, f ->
            Entry(
                originalPos = pos,
                decodedIndex = f.decodedFrameIndex,
                timestampMs = f.timestampMs.coerceAtLeast(0L),
                isSceneChange = f.isSceneChange || pos in matchedCutPositions,
                isHighAnomaly = f.isBlackFrame || f.isExposureJump || f.flickerDelta > 14f,
                isSoftAnomaly = f.isBlurryFrame || f.isFrozenFrame || f.isDuplicateFrame
            )
        }
        return planEntries(entries, cap)
    }

    /**
     * Convenience helper returning selected [ExtractedFrame]s in strict chronological order,
     * capped to [cap] and deduplicated.
     */
    fun selectFramesForGemini(
        frames: List<ExtractedFrame>,
        cap: Int,
        measuredCutTimestampsMs: List<Long> = emptyList()
    ): List<ExtractedFrame> {
        if (frames.isEmpty() || cap <= 0) return emptyList()
        val plan = planForFrames(frames, cap, measuredCutTimestampsMs)
        return plan.selectedSampleIndices.mapNotNull { frames.getOrNull(it) }
    }

    private fun planEntries(rawEntries: List<Entry>, cap: Int): FrameSelectionPlan {
        // Stable chronological order preserving decodedIndex tie-break
        val ordered = rawEntries.sortedWith(compareBy<Entry>({ it.timestampMs }, { it.decodedIndex }))

        // Deduplicate entries that have identical decodedIndex AND timestampMs (keep cut/anomaly flags)
        val deduped = mutableListOf<Entry>()
        for (e in ordered) {
            val prev = deduped.lastOrNull()
            if (prev != null && prev.timestampMs == e.timestampMs && prev.decodedIndex == e.decodedIndex) {
                deduped[deduped.lastIndex] = prev.copy(
                    isSceneChange = prev.isSceneChange || e.isSceneChange,
                    isHighAnomaly = prev.isHighAnomaly || e.isHighAnomaly,
                    isSoftAnomaly = prev.isSoftAnomaly || e.isSoftAnomaly
                )
            } else {
                deduped.add(e)
            }
        }

        if (deduped.isEmpty()) {
            return FrameSelectionPlan(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), 0, "Empty timeline.")
        }

        val lastOrd = deduped.lastIndex
        val cutPositions = deduped.indices.filter { it > 0 && deduped[it].isSceneChange }

        // Build candidate pairs: nearest earlier distinct timestamp before cut + cut frame itself
        val rawPairs = cutPositions.mapIndexed { cutIdx, afterOrd ->
            val afterEntry = deduped[afterOrd]
            val beforeOrd = (afterOrd - 1 downTo 0).firstOrNull {
                deduped[it].timestampMs < afterEntry.timestampMs || deduped[it].decodedIndex < afterEntry.decodedIndex
            }
            Triple(cutIdx, beforeOrd, afterOrd)
        }

        val selectedOrd = linkedSetOf<Int>()
        // 1. Always reserve endpoints (within cap)
        if (selectedOrd.size < cap) selectedOrd.add(0)
        if (selectedOrd.size < cap && lastOrd > 0) selectedOrd.add(lastOrd)

        // 2. Reserve complete cut boundary pairs (evenly distributed if budget is tighter than cut count)
        val includedPairCutIndices = mutableSetOf<Int>()
        if (rawPairs.isNotEmpty()) {
            val pairOrder = spreadIndices(rawPairs.size)
            for (pairListIdx in pairOrder) {
                val (cutIdx, beforeOrd, afterOrd) = rawPairs[pairListIdx]
                val needed = buildList {
                    if (beforeOrd != null && beforeOrd !in selectedOrd) add(beforeOrd)
                    if (afterOrd !in selectedOrd) add(afterOrd)
                }
                if (selectedOrd.size + needed.size <= cap) {
                    needed.forEach { selectedOrd.add(it) }
                    includedPairCutIndices.add(cutIdx)
                }
            }
        }

        // 3. Add non-cut high anomalies spread across the timeline (never exceeding cap)
        val highAnomalyOrds = deduped.indices.filter {
            it !in selectedOrd && !deduped[it].isSceneChange && deduped[it].isHighAnomaly
        }
        val highAnomalyBudget = ((cap - selectedOrd.size) / 2).coerceAtLeast(if (selectedOrd.size < cap) 1 else 0)
        var addedHigh = 0
        for (idx in spreadIndices(highAnomalyOrds.size)) {
            if (selectedOrd.size >= cap || addedHigh >= highAnomalyBudget) break
            val candidate = highAnomalyOrds[idx]
            // Avoid clustering two non-cut anomalies within 120ms if plenty of timeline remains
            val tooClose = selectedOrd.any { abs(deduped[it].timestampMs - deduped[candidate].timestampMs) < 120L }
            if (!tooClose || highAnomalyOrds.size <= 2) {
                selectedOrd.add(candidate)
                addedHigh++
            }
        }

        // 4. Add modest opening-hook coverage (at most 2 extra frames in 0..3000ms) so the hook
        // never crowds out mid/late-clip timeline coverage.
        val hookCandidates = deduped.indices.filter {
            it !in selectedOrd && deduped[it].timestampMs in 1L..3000L
        }
        if (hookCandidates.isNotEmpty() && selectedOrd.size < cap) {
            val hookAlreadySelected = selectedOrd.count { deduped[it].timestampMs in 1L..3000L }
            val maxHookAdds = (2 - hookAlreadySelected).coerceAtLeast(0).coerceAtMost(cap - selectedOrd.size)
            if (maxHookAdds > 0) {
                val targetHookMs = if (maxHookAdds == 1) listOf(1500L) else listOf(1000L, 2500L)
                for (target in targetHookMs) {
                    if (selectedOrd.size >= cap) break
                    val best = hookCandidates
                        .filter { it !in selectedOrd }
                        .minByOrNull { abs(deduped[it].timestampMs - target) }
                    if (best != null && selectedOrd.none { abs(deduped[it].timestampMs - deduped[best].timestampMs) < 250L }) {
                        selectedOrd.add(best)
                    }
                }
            }
        }

        // 5. Fill remaining slots by greedy largest timestamp-gap splitting across the full clip
        while (selectedOrd.size < cap && selectedOrd.size < deduped.size) {
            val sortedSel = selectedOrd.sorted()
            var bestCandidate: Int? = null
            var bestGapScore = -1L

            // Evaluate unselected candidates inside the largest gap first
            for (sIdx in 0 until sortedSel.size - 1) {
                val left = sortedSel[sIdx]
                val right = sortedSel[sIdx + 1]
                val gapMs = deduped[right].timestampMs - deduped[left].timestampMs
                if (right - left <= 1) continue
                val midMs = deduped[left].timestampMs + gapMs / 2L
                val candidate = (left + 1 until right)
                    .filter { it !in selectedOrd }
                    .minByOrNull { abs(deduped[it].timestampMs - midMs) }
                    ?: continue
                val softBonus = if (deduped[candidate].isSoftAnomaly) 150L else 0L
                val score = gapMs + softBonus
                if (score > bestGapScore) {
                    bestGapScore = score
                    bestCandidate = candidate
                }
            }

            if (bestCandidate == null) {
                // Fallback: pick any remaining index farthest in timestamp from already selected set
                bestCandidate = deduped.indices
                    .filter { it !in selectedOrd }
                    .maxByOrNull { cand ->
                        selectedOrd.minOfOrNull { abs(deduped[it].timestampMs - deduped[cand].timestampMs) } ?: Long.MAX_VALUE
                    }
            }
            if (bestCandidate == null) break
            selectedOrd.add(bestCandidate)
        }

        val finalOrds = selectedOrd.sorted().take(cap)
        val finalOrdSet = finalOrds.toSet()

        val cutPairs = rawPairs.map { (cutIdx, beforeOrd, afterOrd) ->
            val beforeEntry = beforeOrd?.let { deduped[it] }
            val afterEntry = deduped[afterOrd]
            val beforeIncluded = beforeOrd != null && beforeOrd in finalOrdSet
            val afterIncluded = afterOrd in finalOrdSet
            val pairIncluded = cutIdx in includedPairCutIndices || (beforeIncluded && afterIncluded)
            CutBoundaryPair(
                cutIndex = cutIdx,
                cutTimestampMs = afterEntry.timestampMs,
                beforeDecodedIndex = beforeEntry?.decodedIndex,
                beforeTimestampMs = beforeEntry?.timestampMs,
                afterDecodedIndex = afterEntry.decodedIndex,
                afterTimestampMs = afterEntry.timestampMs,
                includedInGemini = pairIncluded,
                beforeFrameAvailable = beforeEntry != null,
                afterFrameAvailable = true,
                retrievalNote = when {
                    beforeEntry == null -> "No earlier inspected frame available before cut."
                    pairIncluded -> "Before/after boundary pair included."
                    else -> "Not included in frame budget (${cap}); review locally."
                }
            )
        }

        val uncoveredCuts = cutPairs.filterNot { it.includedInGemini }.map { it.cutTimestampMs }
        val note = buildString {
            append("Selected ${finalOrds.size}/${deduped.size} frame(s) chronologically (cap=$cap). ")
            if (cutPairs.isNotEmpty()) {
                val inc = cutPairs.count { it.includedInGemini }
                append("Cut boundary pairs included: $inc/${cutPairs.size}")
                if (uncoveredCuts.isNotEmpty()) append(" (${uncoveredCuts.size} cut(s) left uncovered due to cap)")
                append(". ")
            } else {
                append("No measured scene cuts; distributed across full timeline with balanced opening coverage.")
            }
        }.trim()

        return FrameSelectionPlan(
            selectedSampleIndices = finalOrds.map { deduped[it].originalPos },
            selectedDecodedIndices = finalOrds.map { deduped[it].decodedIndex },
            selectedTimestampsMs = finalOrds.map { deduped[it].timestampMs },
            cutPairs = cutPairs,
            uncoveredCutTimestampsMs = uncoveredCuts,
            totalCutCount = cutPairs.size,
            selectionNote = note
        )
    }

    /**
     * Returns indices 0 until [count] ordered so that picking prefixes evenly covers the full range
     * (first, last, midpoint, quartiles, ...).
     */
    private fun spreadIndices(count: Int): List<Int> {
        if (count <= 0) return emptyList()
        if (count == 1) return listOf(0)
        if (count == 2) return listOf(0, 1)
        val result = mutableListOf<Int>()
        val used = mutableSetOf<Int>()
        fun add(i: Int) {
            if (i in 0 until count && used.add(i)) result.add(i)
        }
        add(0)
        add(count - 1)
        val queue = ArrayDeque<Pair<Int, Int>>()
        queue.add(0 to count - 1)
        while (queue.isNotEmpty()) {
            val (lo, hi) = queue.removeFirst()
            if (hi - lo <= 1) continue
            val mid = (lo + hi) / 2
            add(mid)
            queue.add(lo to mid)
            queue.add(mid to hi)
        }
        return result
    }
}
