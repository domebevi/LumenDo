package dev.odinportal.lumen.home.update

import android.Manifest
import android.app.Application
import android.content.pm.PackageInfo
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import dev.odinportal.lumen.home.AndroidSystemActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** LumenDo (user, 2027-01-01): RetroArch's stable app has no All files access to turn on. */
@RunWith(RobolectricTestRunner::class)
class FilesPermissionTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun asks(vararg permissions: String, given: Boolean = false) = PackageInfo().apply {
        packageName = "com.retroarch.aarch64"
        requestedPermissions = arrayOf(*permissions)
        requestedPermissionsFlags = IntArray(permissions.size) { if (given) PackageInfo.REQUESTED_PERMISSION_GRANTED else 0 }
    }

    @Test
    fun whatAnEmulatorAsksForSaysWhatIsMissing() {
        val storage = arrayOf(Manifest.permission.INTERNET, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        assertEquals(FilesPermission.STORAGE_MISSING, FilesPermission.of(asks(*storage)))
        assertEquals(FilesPermission.STORAGE_GIVEN, FilesPermission.of(asks(*storage, given = true)))
        assertEquals(FilesPermission.ALL_FILES, FilesPermission.of(asks(*storage, Manifest.permission.MANAGE_EXTERNAL_STORAGE, given = true)))
        assertEquals(FilesPermission.NONE, FilesPermission.of(asks(Manifest.permission.INTERNET)))
        assertNull(FilesPermission.of(app, "com.retroarch.aarch64"))
    }

    @Test
    fun theOpenedPageIsOneWhereItCanBeAllowed() {
        fun opened(info: PackageInfo): String? {
            shadowOf(app.packageManager).installPackage(info)
            AndroidSystemActions(app).openAllFilesAccess(info.packageName)
            return shadowOf(app).nextStartedActivity?.action
        }
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened(asks(Manifest.permission.WRITE_EXTERNAL_STORAGE)))
        assertEquals(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, opened(asks(Manifest.permission.MANAGE_EXTERNAL_STORAGE)))
    }
}
