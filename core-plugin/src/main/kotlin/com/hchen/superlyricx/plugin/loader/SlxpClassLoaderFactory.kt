package com.hchen.superlyricx.plugin.loader

import dalvik.system.InMemoryDexClassLoader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.ZipInputStream

/**
 * Loads `.slxp` archives directly into memory using [InMemoryDexClassLoader]
 * (100% compatible with Android 11-17 W^X / read-only DCL policies and libxposed `openRemoteFile`).
 */
object SlxpClassLoaderFactory {
    private const val MAX_ASSET_TOTAL_BYTES = 4 * 1024 * 1024

    data class LoadedSlxp(
        val classLoader: ClassLoader,
        private val assets: Map<String, ByteArray>,
    ) {
        fun openAsset(path: String): InputStream? {
            val normalized = path.trimStart('/')
            val key = if (normalized.startsWith("assets/")) normalized else "assets/$normalized"
            return assets[key]?.let { ByteArrayInputStream(it) }
        }
    }

    fun loadFromFile(
        file: File,
        hostClassLoader: ClassLoader,
    ): LoadedSlxp = FileInputStream(file).use { loadFromStream(it, hostClassLoader) }

    fun loadFromStream(
        input: InputStream,
        hostClassLoader: ClassLoader,
    ): LoadedSlxp {
        val dexEntries = ArrayList<Pair<String, ByteBuffer>>()
        val assets = HashMap<String, ByteArray>()
        var assetBytes = 0

        ZipInputStream(input).use { zis ->
            val buf = ByteArray(8192)
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name
                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }
                when {
                    name == "classes.dex" || Regex("^classes[2-9]\\d*\\.dex$").matches(name) -> {
                        val out = ByteArrayOutputStream()
                        while (true) {
                            val r = zis.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                        }
                        dexEntries += name to ByteBuffer.wrap(out.toByteArray())
                    }
                    name.startsWith("assets/") && !name.contains("..") -> {
                        val out = ByteArrayOutputStream()
                        while (true) {
                            val r = zis.read(buf)
                            if (r <= 0) break
                            assetBytes += r
                            if (assetBytes > MAX_ASSET_TOTAL_BYTES) break
                            out.write(buf, 0, r)
                        }
                        if (assetBytes <= MAX_ASSET_TOTAL_BYTES) {
                            assets[name] = out.toByteArray()
                        }
                    }
                }
                zis.closeEntry()
            }
        }

        require(dexEntries.isNotEmpty()) { "Archive contains no DEX bytecode" }

        // Ensure classes.dex precedes classes2.dex, classes3.dex, ...
        dexEntries.sortBy { (name, _) ->
            if (name == "classes.dex") 1
            else name.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: Int.MAX_VALUE
        }

        val buffers = dexEntries.map { it.second }.toTypedArray()
        val parent = HostApiFilteringClassLoader(hostClassLoader)
        val loader = InMemoryDexClassLoader(buffers, parent)
        return LoadedSlxp(classLoader = loader, assets = assets)
    }
}
