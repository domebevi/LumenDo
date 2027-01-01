package dev.odinportal.lumen.home.update

import android.Manifest
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build

/**
 * LumenDo: what an emulator asks Android for to reach SYSTEMS. RetroArch's stable app (1.22.2) is built for Android 9 and asks
 * only for the storage permission: on Android's All files access page its switch can't be pressed (user, 2027-01-01).
 */
enum class FilesPermission {
    /** Its All files access can be turned on. */
    ALL_FILES,
    STORAGE_GIVEN,
    STORAGE_MISSING,

    /** Nothing Android has a switch for: it asks for neither, or is given each folder in the app itself. */
    NONE,
    ;

    companion object {
        fun of(info: PackageInfo): FilesPermission {
            val asked = info.requestedPermissions.orEmpty()
            if (Manifest.permission.MANAGE_EXTERNAL_STORAGE in asked) return ALL_FILES
            val storage = asked.indexOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            // for Android 11 and up that permission opens nothing, and its page doesn't show it (PPSSPP: user, 2027-01-01)
            if (storage < 0 || (info.applicationInfo?.targetSdkVersion ?: 0) >= Build.VERSION_CODES.R) return NONE
            val given = (info.requestedPermissionsFlags?.getOrNull(storage) ?: 0) and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
            return if (given) STORAGE_GIVEN else STORAGE_MISSING
        }

        /** Null when [packageName] isn't there. */
        fun of(context: Context, packageName: String): FilesPermission? = try {
            of(context.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS))
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }
}
