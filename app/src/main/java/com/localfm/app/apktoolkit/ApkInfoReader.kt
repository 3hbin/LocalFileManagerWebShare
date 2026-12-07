package com.localfm.app.apktoolkit

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.util.zip.ZipFile

data class ApkInfo(
    val path: String,
    val packageName: String?,
    val versionName: String?,
    val versionCode: Long?,
    val label: String?,
    val minSdk: Int?,
    val targetSdk: Int?,
    val permissions: List<String>,
    val activities: List<String>,
    val zipEntries: Int,
    val hasDex: Boolean,
    val hasResources: Boolean,
    val hasManifest: Boolean,
    val sizeBytes: Long,
    val isValidZip: Boolean,
    val error: String? = null
)

object ApkInfoReader {
    fun read(ctx: Context, apk: File): ApkInfo {
        if (!apk.isFile) {
            return ApkInfo(apk.path, null, null, null, null, null, null, emptyList(), emptyList(),
                0, false, false, false, 0, false, "Not a file")
        }
        if (!apk.name.lowercase().endsWith(".apk") && !apk.name.lowercase().endsWith(".apex")) {
            // still try if zip
        }
        val pm = ctx.packageManager
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES
        @Suppress("DEPRECATION")
        val pkg = try {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageArchiveInfo(apk.absolutePath, flags)
            }
        } catch (e: Exception) {
            null
        }
        pkg?.applicationInfo?.sourceDir = apk.absolutePath
        pkg?.applicationInfo?.publicSourceDir = apk.absolutePath
        val label = try { pkg?.applicationInfo?.loadLabel(pm)?.toString() } catch (_: Exception) { null }
        val perms = pkg?.requestedPermissions?.toList().orEmpty()
        val acts = pkg?.activities?.mapNotNull { it.name }.orEmpty()
        val vc = when {
            pkg == null -> null
            Build.VERSION.SDK_INT >= 28 -> pkg.longVersionCode
            else -> @Suppress("DEPRECATION") pkg.versionCode.toLong()
        }
        var entries = 0
        var hasDex = false
        var hasRes = false
        var hasMan = false
        var validZip = false
        var err: String? = null
        try {
            ZipFile(apk).use { z ->
                validZip = true
                val en = z.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    entries++
                    val n = e.name
                    if (n.startsWith("classes") && n.endsWith(".dex")) hasDex = true
                    if (n == "resources.arsc") hasRes = true
                    if (n == "AndroidManifest.xml") hasMan = true
                }
            }
        } catch (e: Exception) {
            err = e.message
        }
        val app = pkg?.applicationInfo
        return ApkInfo(
            path = apk.absolutePath,
            packageName = pkg?.packageName,
            versionName = pkg?.versionName,
            versionCode = vc,
            label = label,
            minSdk = if (Build.VERSION.SDK_INT >= 24) app?.minSdkVersion else null,
            targetSdk = app?.targetSdkVersion,
            permissions = perms,
            activities = acts,
            zipEntries = entries,
            hasDex = hasDex,
            hasResources = hasRes,
            hasManifest = hasMan,
            sizeBytes = apk.length(),
            isValidZip = validZip,
            error = err
        )
    }
}
