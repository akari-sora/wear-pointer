package dev.wearpointer.phone

import android.content.Context

/** Phone-only settings. Role, mode and DPI are kept by PointerRuntime in the shared prefs. */
internal object PhonePrefs {
    private const val FILE = "wear-pointer-phone"
    private const val KEY_VOLUME_KEYS = "volume_keys"

    fun volumeKeys(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_VOLUME_KEYS, true)

    fun setVolumeKeys(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VOLUME_KEYS, enabled)
            .apply()
    }
}
