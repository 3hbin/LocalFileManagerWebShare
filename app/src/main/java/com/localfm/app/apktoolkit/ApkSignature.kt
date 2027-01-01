package com.localfm.app.apktoolkit

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

data class ApkSigInfo(
    val hasSigningInfo: Boolean,
    val schemeSummary: String,
    val certDigests: List<String>,
    val error: String? = null
)

/**
 * Read signing info via PackageManager. Does NOT perform custom resigning.
 * Resigning APKs requires apksigner/jarsigner + keystore on a full build machine —
 * not shipped as a silent "success" button here.
 */
object ApkSignature {
    fun inspect(ctx: Context, apk: File): ApkSigInfo {
        val pm = ctx.packageManager
        return try {
            @Suppress("DEPRECATION")
            val flags = if (Build.VERSION.SDK_INT >= 28) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val pkg = if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apk.absolutePath, flags)
            } ?: return ApkSigInfo(false, "none", emptyList(), "PackageManager could not parse APK")

            if (Build.VERSION.SDK_INT >= 28) {
                val si = pkg.signingInfo
                if (si == null) return ApkSigInfo(false, "none", emptyList(), "No signingInfo")
                val certs = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
                val digests = certs?.map { c ->
                    val md = java.security.MessageDigest.getInstance("SHA-256")
                    md.update(c.toByteArray())
                    md.digest().joinToString(":") { "%02X".format(it) }
                }.orEmpty()
                val scheme = when {
                    si.hasMultipleSigners() -> "multiple-signers"
                    digests.isNotEmpty() -> "v1/v2/v3 (PM)"
                    else -> "unknown"
                }
                ApkSigInfo(digests.isNotEmpty(), scheme, digests)
            } else {
                @Suppress("DEPRECATION")
                val sigs = pkg.signatures
                val digests = sigs?.map { s ->
                    val md = java.security.MessageDigest.getInstance("SHA-256")
                    md.update(s.toByteArray())
                    md.digest().joinToString(":") { "%02X".format(it) }
                }.orEmpty()
                ApkSigInfo(digests.isNotEmpty(), "legacy-signatures", digests)
            }
        } catch (e: Exception) {
            ApkSigInfo(false, "error", emptyList(), e.message)
        }
    }
}
