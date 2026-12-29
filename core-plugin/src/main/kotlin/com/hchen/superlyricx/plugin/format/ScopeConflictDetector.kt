/*
 * This file is part of SuperLyricX.
 *
 * Copyright (C) 2026 HChenX
 *
 * SuperLyricX is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * SuperLyricX is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with SuperLyricX. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.hchen.superlyricx.plugin.format

/**
 * Pure Kotlin scope conflict & reference-counted LSPosed scope lifecycle calculator.
 */
object ScopeConflictDetector {

    val PROTECTED_SCOPES: Set<String> = setOf("system", "android", "com.hchen.superlyricx")

    data class ScopeConflict(
        val otherPluginId: String,
        val otherPluginName: String,
        val otherKind: PluginKind,
        val overlappingPackages: List<String>,
        val isWildcardOverlap: Boolean,
    )

    data class ScopeRemovalPlan(
        val toRemove: List<String>,
        val retainedInUse: List<String>,
    )

    /**
     * Detects overlapping scopes between [candidate] and [others].
     *
     * @param onlyEnabled when true, checks only currently enabled plugins in [others]
     */
    fun detectConflicts(
        candidate: PluginManifest,
        others: List<InstalledPluginRecord>,
        onlyEnabled: Boolean = true,
    ): List<ScopeConflict> {
        val candidateSet = candidate.targetPackages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (candidateSet.isEmpty()) return emptyList()
        val candidateWildcard = "*" in candidateSet
        val candidateConcrete = candidateSet - "*"

        val conflicts = ArrayList<ScopeConflict>()
        for (other in others) {
            if (other.manifest.id == candidate.id) continue
            if (onlyEnabled && !other.enabled) continue
            val otherSet = other.manifest.targetPackages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            if (otherSet.isEmpty()) continue
            val otherWildcard = "*" in otherSet
            val otherConcrete = otherSet - "*"

            val exactOverlap = (candidateConcrete intersect otherConcrete).sorted()
            val wildcardOverlap = (candidateWildcard && otherSet.isNotEmpty()) || (otherWildcard && candidateSet.isNotEmpty())

            if (exactOverlap.isNotEmpty() || wildcardOverlap) {
                val overlapList = when {
                    exactOverlap.isNotEmpty() -> exactOverlap
                    candidateWildcard && otherConcrete.isNotEmpty() -> otherConcrete.sorted()
                    otherWildcard && candidateConcrete.isNotEmpty() -> candidateConcrete.sorted()
                    else -> listOf("*")
                }
                conflicts.add(
                    ScopeConflict(
                        otherPluginId = other.manifest.id,
                        otherPluginName = other.manifest.name,
                        otherKind = other.manifest.kind,
                        overlappingPackages = overlapList,
                        isWildcardOverlap = exactOverlap.isEmpty() && wildcardOverlap,
                    )
                )
            }
        }
        return conflicts
    }

    /**
     * Computes which concrete LSPosed scopes should be removed when [target] is disabled or uninstalled.
     *
     * - Non-hook (`RESOLVER`) plugins never request or remove LSPosed scopes.
     * - Any scope still declared by at least one remaining **enabled** `APP_HOOK`/`HYBRID` plugin is retained.
     * - Protected system scopes (`system`, `android`, `com.hchen.superlyricx`) are never removed.
     */
    fun computeRemovableHookScopes(
        target: InstalledPluginRecord,
        remainingRecords: List<InstalledPluginRecord>,
        currentLspScope: Set<String>,
    ): ScopeRemovalPlan {
        if (!target.manifest.supportsAppHook) {
            return ScopeRemovalPlan(emptyList(), emptyList())
        }
        val targetConcrete = target.manifest.targetPackages
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "*" }
            .toSet()
        if (targetConcrete.isEmpty()) {
            return ScopeRemovalPlan(emptyList(), emptyList())
        }

        val stillUsedByEnabledHooks = remainingRecords
            .asSequence()
            .filter { it.manifest.id != target.manifest.id && it.enabled && it.manifest.supportsAppHook }
            .flatMap { it.manifest.targetPackages.asSequence() }
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "*" }
            .toSet()

        val retained = (targetConcrete intersect stillUsedByEnabledHooks).sorted()
        val toRemove = (targetConcrete - stillUsedByEnabledHooks - PROTECTED_SCOPES)
            .filter { it in currentLspScope }
            .sorted()

        return ScopeRemovalPlan(toRemove = toRemove, retainedInUse = retained)
    }
}
