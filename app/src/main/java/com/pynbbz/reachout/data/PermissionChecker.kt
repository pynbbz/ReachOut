package com.pynbbz.reachout.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

data class PermissionSnapshot(
    val beeperReadGranted: Boolean,
    val callLogGranted: Boolean,
    val contactsGranted: Boolean,
    val smsGranted: Boolean,
    val beeperAppInstalled: Boolean,
    val beeperProviderResolved: Boolean
)

object PermissionChecker {

    const val PERMISSION_BEEPER_READ = "com.beeper.android.permission.READ_PERMISSION"
    const val PERMISSION_CALL_LOG = android.Manifest.permission.READ_CALL_LOG
    const val PERMISSION_CONTACTS = android.Manifest.permission.READ_CONTACTS
    const val PERMISSION_SMS = android.Manifest.permission.READ_SMS

    const val BEEPER_PACKAGE = "com.beeper.android"
    const val BEEPER_AUTHORITY = "com.beeper.api"

    fun isGranted(context: Context, permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun isBeeperInstalled(context: Context): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    BEEPER_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(BEEPER_PACKAGE, 0)
            }
            true
        }.getOrDefault(false)
    }

    fun isBeeperProviderResolved(context: Context): Boolean {
        return runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveContentProvider(
                    BEEPER_AUTHORITY,
                    PackageManager.ComponentInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveContentProvider(BEEPER_AUTHORITY, 0)
            }
            info != null
        }.getOrDefault(false)
    }

    fun snapshot(context: Context): PermissionSnapshot {
        return PermissionSnapshot(
            beeperReadGranted = isGranted(context, PERMISSION_BEEPER_READ),
            callLogGranted = isGranted(context, PERMISSION_CALL_LOG),
            contactsGranted = isGranted(context, PERMISSION_CONTACTS),
            smsGranted = isGranted(context, PERMISSION_SMS),
            beeperAppInstalled = isBeeperInstalled(context),
            beeperProviderResolved = isBeeperProviderResolved(context)
        )
    }
}
