package com.recorderone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Records that Android has completed booting.
 * Call monitoring itself is handled by the manifest-registered PhoneStateReceiver;
 * a permanently running process is not required for system broadcasts.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            context.getSharedPreferences("recorder_one", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("boot_receiver_ready", true)
                .putLong("last_boot_receiver_at", System.currentTimeMillis())
                .apply()
        }
    }
}