/*
 * This file is part of SuperLyricX.
 *
 * Copyright (C) 2026 HChenX
 *
 * SuperLyricX Plugin API is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 2.1 of the License, or
 * (at your option) any later version.
 *
 * SuperLyricX Plugin API is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with SuperLyricX. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package com.hchen.superlyricx.plugin.api

import android.content.pm.ApplicationInfo
import io.github.libxposed.api.XposedInterface
import java.io.InputStream

/**
 * Context supplied to a [LyricResolverPlugin] running inside SuperLyricX's isolated `:plugin` process.
 */
interface ResolverPluginContext {
    val pluginId: String
    val hostVersionCode: Int
    val http: PluginHttpClient
    val parser: PluginLyricParser
    val config: PluginConfig
    val cache: PluginCache
    val logger: PluginLogger
    val core: CoreEngineFacade

    /** Opens a static file bundled under `assets/` inside this plugin's `.slxp` archive. */
    fun openAsset(path: String): InputStream?
}

/**
 * Per-track resolution context passed to [LyricResolverPlugin.resolve].
 */
interface TrackResolveContext {
    val track: TrackSnapshot
    val trackEpoch: Long
    val isCancelled: Boolean
    val core: CoreEngineFacade
    val http: PluginHttpClient
    val parser: PluginLyricParser
    val config: PluginConfig
    val cache: PluginCache
    val logger: PluginLogger
}

/**
 * Entry point for resolver / strategy plugins executed in SuperLyricX's isolated `:plugin` process.
 */
interface LyricResolverPlugin {
    fun onLoad(context: ResolverPluginContext) {}

    fun onUnload() {}

    /**
     * Evaluates a track and returns the plugin's decision:
     * - [ResolveResult.Handled]: submit lyrics (optionally enabling core offset calibration)
     * - [ResolveResult.ExplicitNoLyrics]: mark track as explicit instrumental / no-lyrics
     * - [ResolveResult.Hold]: hold core pipeline briefly while preparing async submission
     * - [ResolveResult.Proceed]: delegate to next plugin or SuperLyricX core (optionally with [TrackOverride])
     */
    fun resolve(context: TrackResolveContext): ResolveResult

    fun onPlaybackStateChanged(snapshot: TrackSnapshot) {}

    /**
     * Receives an authenticated message sent by this same `HYBRID` plugin's [AppHookPlugin]
     * via [AppPluginBridge.sendToResolver], executed on a worker thread inside SuperLyricX's
     * isolated `:plugin` process.
     */
    fun onAppHookMessage(
        packageName: String,
        action: String,
        payload: String,
    ) {}
}

/**
 * Context supplied to an [AppHookPlugin] executing inside a targeted music app process.
 */
interface AppHookContext {
    val pluginId: String
    val hostVersionCode: Int
    val packageName: String
    val processName: String
    val appClassLoader: ClassLoader
    val applicationInfo: ApplicationInfo
    val xposed: XposedInterface
    val dexKit: PluginDexKitProvider
    val bridge: AppPluginBridge
    val http: PluginHttpClient
    val parser: PluginLyricParser
    val config: PluginConfig
    val logger: PluginLogger

    /** Opens a static file bundled under `assets/` inside this plugin's `.slxp` archive. */
    fun openAsset(path: String): InputStream?
}

/**
 * Entry point for target-app hook plugins executed inside a declared music app's process.
 */
interface AppHookPlugin {
    fun onHookPackage(context: AppHookContext)
}
