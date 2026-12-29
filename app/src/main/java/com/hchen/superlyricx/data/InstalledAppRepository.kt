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

package com.hchen.superlyricx.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import com.hchen.superlyricx.service.config.SlxPrefs
import java.text.Collator
import java.util.Locale

@Immutable
data class BlacklistAppItem(
    val packageName: String,
    val appName: String,
    val isMediaCandidate: Boolean,
    val isSystemApp: Boolean,
)

/**
 * Queries launchable apps and filters to media/audio/video-capable candidates so the
 * blacklist screen stays focused instead of dumping every system package on the device.
 *
 * Results are cached in memory and scanned via bulk PackageManager queries so entering the
 * blacklist screen or toggling "Show all apps" never stalls transitions or triggers repeated IPCs.
 */
object InstalledAppRepository {

    private const val ACTION_MEDIA_BROWSER = "android.media.browse.MediaBrowserService"
    private const val PERM_FGS_MEDIA_PLAYBACK = "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"
    private const val FGS_TYPE_MEDIA_PLAYBACK = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK

    private val iconCache = object : LruCache<String, ImageBitmap>(192) {}
    private val scanLock = Any()

    @Volatile
    private var cachedLaunchableApps: List<BlacklistAppItem>? = null

    fun warmUp(context: Context) {
        if (cachedLaunchableApps != null) return
        ensureScanned(context.applicationContext, forceRefresh = false)
    }

    /**
     * Synchronous O(N) in-memory filter over the already-scanned launchable app cache.
     * Returns `null` only if the cache has not been populated yet.
     */
    fun getCachedApps(
        blacklistedPackages: Set<String>,
        includeAllLaunchable: Boolean,
    ): List<BlacklistAppItem>? {
        val base = cachedLaunchableApps ?: return null
        return filterCached(base, blacklistedPackages, includeAllLaunchable)
    }

    fun loadApps(
        context: Context,
        blacklistedPackages: Set<String>,
        includeAllLaunchable: Boolean,
        forceRefresh: Boolean = false,
    ): List<BlacklistAppItem> {
        val appContext = context.applicationContext
        val base = ensureScanned(appContext, forceRefresh = forceRefresh)
        val missingBlacklisted = blacklistedPackages.filter { pkg ->
            pkg !in SlxPrefs.PROTECTED_CORE_PACKAGES && base.none { it.packageName == pkg }
        }
        if (missingBlacklisted.isEmpty()) {
            return filterCached(base, blacklistedPackages, includeAllLaunchable)
        }

        // Include already-blacklisted apps whose launcher activity is hidden or disabled.
        val pm = appContext.packageManager
        val extras = ArrayList<BlacklistAppItem>(missingBlacklisted.size)
        for (pkg in missingBlacklisted) {
            val ai = getApplicationInfoCompat(pm, pkg) ?: continue
            val label = safeLabel(pm, ai, pkg)
            val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            extras.add(
                BlacklistAppItem(
                    packageName = pkg,
                    appName = label,
                    isMediaCandidate = true,
                    isSystemApp = isSystem,
                )
            )
        }
        if (extras.isEmpty()) {
            return filterCached(base, blacklistedPackages, includeAllLaunchable)
        }
        val merged = ArrayList<BlacklistAppItem>(base.size + extras.size)
        merged.addAll(filterCached(base, blacklistedPackages, includeAllLaunchable))
        merged.addAll(extras)
        sortApps(merged)
        return merged
    }

    fun getCachedIcon(packageName: String): ImageBitmap? = iconCache.get(packageName)

    fun loadIcon(context: Context, packageName: String, sizePx: Int = 96): ImageBitmap? {
        iconCache.get(packageName)?.let { return it }
        return try {
            val drawable = context.applicationContext.packageManager.getApplicationIcon(packageName)
            val bitmap = drawableToBitmap(drawable, sizePx)
            bitmap.asImageBitmap().also { iconCache.put(packageName, it) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun ensureScanned(appContext: Context, forceRefresh: Boolean): List<BlacklistAppItem> {
        if (!forceRefresh) {
            cachedLaunchableApps?.let { return it }
        }
        synchronized(scanLock) {
            if (!forceRefresh) {
                cachedLaunchableApps?.let { return it }
            }
            val scanned = scanLaunchableApps(appContext.packageManager)
            cachedLaunchableApps = scanned
            return scanned
        }
    }

    private fun filterCached(
        base: List<BlacklistAppItem>,
        blacklistedPackages: Set<String>,
        includeAllLaunchable: Boolean,
    ): List<BlacklistAppItem> {
        if (includeAllLaunchable) return base
        return base.filter { it.isMediaCandidate || it.packageName in blacklistedPackages }
    }

    private fun scanLaunchableApps(pm: PackageManager): List<BlacklistAppItem> {
        val mediaButtonPkgs = queryPackagesForReceiver(pm, Intent.ACTION_MEDIA_BUTTON)
        val mediaBrowserPkgs = queryPackagesForService(pm, ACTION_MEDIA_BROWSER)

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchableMap = LinkedHashMap<String, ApplicationInfo>()
        for (ri in queryActivitiesCompat(pm, launcherIntent)) {
            val ai = ri.activityInfo?.applicationInfo ?: continue
            val pkg = ai.packageName ?: continue
            if (pkg in SlxPrefs.PROTECTED_CORE_PACKAGES) continue
            launchableMap.putIfAbsent(pkg, ai)
        }

        // Single bulk PackageManager IPC instead of ~150-250 sequential getPackageInfo calls.
        val bulkPkgInfo = getInstalledPackagesMap(
            pm,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES,
        )

        val results = ArrayList<BlacklistAppItem>(launchableMap.size)
        for ((pkg, appInfo) in launchableMap) {
            val isMedia = pkg in mediaButtonPkgs ||
                pkg in mediaBrowserPkgs ||
                isMediaCategory(appInfo) ||
                hasMediaPlaybackManifestSignal(pm, pkg, bulkPkgInfo[pkg])

            val label = safeLabel(pm, appInfo, pkg)
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            results.add(
                BlacklistAppItem(
                    packageName = pkg,
                    appName = label,
                    isMediaCandidate = isMedia,
                    isSystemApp = isSystem,
                )
            )
        }

        sortApps(results)
        return results
    }

    private fun safeLabel(pm: PackageManager, appInfo: ApplicationInfo, fallbackPkg: String): String =
        try {
            pm.getApplicationLabel(appInfo).toString().trim()
        } catch (_: Throwable) {
            ""
        }.ifBlank { fallbackPkg }

    private fun sortApps(list: MutableList<BlacklistAppItem>) {
        val collator = Collator.getInstance(Locale.getDefault()).apply {
            strength = Collator.PRIMARY
        }
        list.sortWith(
            compareBy<BlacklistAppItem, String>(collator) { it.appName }
                .thenBy { it.packageName }
        )
    }

    private fun isMediaCategory(info: ApplicationInfo): Boolean =
        info.category == ApplicationInfo.CATEGORY_AUDIO ||
            info.category == ApplicationInfo.CATEGORY_VIDEO

    private fun hasMediaPlaybackManifestSignal(
        pm: PackageManager,
        packageName: String,
        preloaded: PackageInfo?,
    ): Boolean {
        val pkgInfo = preloaded ?: getPackageInfoCompat(
            pm,
            packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES,
        ) ?: return false

        val perms = pkgInfo.requestedPermissions
        if (perms != null && perms.any { it == PERM_FGS_MEDIA_PLAYBACK }) {
            return true
        }
        val services = pkgInfo.services
        if (services != null) {
            for (service in services) {
                if ((service.foregroundServiceType and FGS_TYPE_MEDIA_PLAYBACK) != 0) {
                    return true
                }
            }
        }
        return false
    }

    @Suppress("DEPRECATION")
    @SuppressLint("QueryPermissionsNeeded")
    private fun getInstalledPackagesMap(pm: PackageManager, flags: Int): Map<String, PackageInfo> =
        try {
            val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getInstalledPackages(flags)
            }
            val map = HashMap<String, PackageInfo>(list.size)
            for (info in list) {
                val pkg = info.packageName
                if (pkg.isNotEmpty()) map[pkg] = info
            }
            map
        } catch (_: Throwable) {
            emptyMap()
        }

    @Suppress("DEPRECATION")
    private fun queryActivitiesCompat(pm: PackageManager, intent: Intent) =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                pm.queryIntentActivities(intent, 0)
            }
        } catch (_: Throwable) {
            emptyList()
        }

    @Suppress("DEPRECATION")
    private fun queryPackagesForReceiver(pm: PackageManager, action: String): Set<String> =
        try {
            val intent = Intent(action)
            val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryBroadcastReceivers(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                pm.queryBroadcastReceivers(intent, 0)
            }
            list.mapNotNull { it.activityInfo?.packageName }.toHashSet()
        } catch (_: Throwable) {
            emptySet()
        }

    @Suppress("DEPRECATION")
    private fun queryPackagesForService(pm: PackageManager, action: String): Set<String> =
        try {
            val intent = Intent(action)
            val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                pm.queryIntentServices(intent, 0)
            }
            list.mapNotNull { it.serviceInfo?.packageName }.toHashSet()
        } catch (_: Throwable) {
            emptySet()
        }

    @Suppress("DEPRECATION")
    private fun getApplicationInfoCompat(pm: PackageManager, packageName: String): ApplicationInfo? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                pm.getApplicationInfo(packageName, 0)
            }
        } catch (_: Throwable) {
            null
        }

    @Suppress("DEPRECATION")
    private fun getPackageInfoCompat(pm: PackageManager, packageName: String, flags: Int): PackageInfo? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageInfo(packageName, flags)
            }
        } catch (_: Throwable) {
            null
        }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val src = drawable.bitmap
            if (src.width <= sizePx * 2 && src.height <= sizePx * 2) return src
        }
        val bmp = createBitmap(sizePx, sizePx)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bmp
    }
}
