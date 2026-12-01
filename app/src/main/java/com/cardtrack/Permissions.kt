package com.cardtrack

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

object Permissions {
    private fun granted(c: Context, p: String) =
        ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    fun hasSms(c: Context): Boolean =
        granted(c, Manifest.permission.RECEIVE_SMS) && granted(c, Manifest.permission.READ_SMS)

    fun hasNotifications(c: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(c, Manifest.permission.POST_NOTIFICATIONS)

    val sms: Array<String> = arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)

    /** Everything the app needs, asked in one go on first launch. */
    val all: Array<String>
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            sms + Manifest.permission.POST_NOTIFICATIONS
        } else {
            sms
        }
}
