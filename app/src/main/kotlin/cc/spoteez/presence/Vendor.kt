package cc.spoteez.presence

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/** Phones whose own battery savers stop apps that have not been opened for a while, and where to forbid that. */
enum class Vendor(val hint: Int, private vararg val makers: String) {
    SAMSUNG(R.string.sleep_samsung, "samsung"),
    XIAOMI(R.string.sleep_autostart, "xiaomi", "redmi", "poco"),
    HUAWEI(R.string.sleep_autostart, "huawei", "honor"),
    OPPO(R.string.sleep_autostart, "oppo", "realme", "oneplus"),
    VIVO(R.string.sleep_autostart, "vivo", "iqoo"),
    OTHER(R.string.sleep_other, "tecno", "infinix", "itel", "meizu", "asus", "lenovo", "nothing", "hmd global", "nokia");

    private val screens: List<Intent>
        get() = when (this) {
            SAMSUNG -> listOf(
                Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY")
                    .setPackage("com.samsung.android.lool").putExtra("activity_type", 2),
            )
            XIAOMI -> listOf(screen("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
            HUAWEI -> listOf(
                screen("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                screen("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            )
            OPPO -> listOf(screen("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"))
            VIVO -> listOf(screen("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"))
            OTHER -> emptyList()
        }

    /** Vendors move these screens around, so the app's own page in the settings is always the last resort. */
    fun openSettings(context: Context) {
        if (screens.none(context::open)) {
            context.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }
    }

    companion object {
        val current: Vendor? = Build.MANUFACTURER.lowercase().let { maker -> entries.firstOrNull { maker in it.makers } }

        private fun screen(pkg: String, activity: String) = Intent().setComponent(ComponentName(pkg, activity))
    }
}
