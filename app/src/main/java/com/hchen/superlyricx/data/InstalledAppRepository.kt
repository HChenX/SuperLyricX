package com.hchen.superlyricx.data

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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import com.hchen.superlyricx.service.config.SlxPrefs
import java.text.Collator
import java.util.Locale

data class BlacklistAppItem(
    val packageName: String,
    val appName: String,
    val isMediaCandidate: Boolean,
    val isSystemApp: Boolean,
)

/**
 * Queries launchable apps and filters to media/audio/video-capable candidates so the
 * blacklist screen stays focused instead of dumping every system package on the device.
 */
object InstalledAppRepository {

    private const val ACTION_MEDIA_BROWSER = "android.media.browse.MediaBrowserService"
    private const val PERM_FGS_MEDIA_PLAYBACK = "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"
    private const val FGS_TYPE_MEDIA_PLAYBACK = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK

    private val iconCache = object : LruCache<String, ImageBitmap>(128) {}

    fun loadApps(
        context: Context,
        blacklistedPackages: Set<String>,
        includeAllLaunchable: Boolean,
    ): List<BlacklistAppItem> {
        val pm = context.packageManager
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

        // Always keep already-blacklisted apps visible even if their launcher icon is hidden.
        for (pkg in blacklistedPackages) {
            if (pkg in SlxPrefs.PROTECTED_CORE_PACKAGES || pkg in launchableMap) continue
            getApplicationInfoCompat(pm, pkg)?.let { launchableMap[pkg] = it }
        }

        val results = ArrayList<BlacklistAppItem>(launchableMap.size)
        for ((pkg, appInfo) in launchableMap) {
            val isBlacklisted = pkg in blacklistedPackages
            val isMedia = isBlacklisted ||
                pkg in mediaButtonPkgs ||
                pkg in mediaBrowserPkgs ||
                isMediaCategory(appInfo) ||
                hasMediaPlaybackManifestSignal(pm, pkg)

            if (!includeAllLaunchable && !isMedia) continue

            val label = try {
                pm.getApplicationLabel(appInfo).toString().trim()
            } catch (_: Throwable) {
                ""
            }.ifBlank { pkg }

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

        val collator = Collator.getInstance(Locale.getDefault()).apply {
            strength = Collator.PRIMARY
        }
        results.sortWith(
            compareBy<BlacklistAppItem, String>(collator) { it.appName }
                .thenBy { it.packageName }
        )
        return results
    }

    fun loadIcon(context: Context, packageName: String, sizePx: Int = 96): ImageBitmap? {
        iconCache.get(packageName)?.let { return it }
        return try {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            val bitmap = drawableToBitmap(drawable, sizePx)
            bitmap.asImageBitmap().also { iconCache.put(packageName, it) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isMediaCategory(info: ApplicationInfo): Boolean =
        info.category == ApplicationInfo.CATEGORY_AUDIO ||
            info.category == ApplicationInfo.CATEGORY_VIDEO

    private fun hasMediaPlaybackManifestSignal(pm: PackageManager, packageName: String): Boolean {
        val pkgInfo = getPackageInfoCompat(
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
