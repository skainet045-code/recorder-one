package com.recorderone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager

class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        val message = when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> "Входящий вызов: телефон звонит"
            TelephonyManager.EXTRA_STATE_OFFHOOK -> "Вызов активен (разговор или набор номера)"
            TelephonyManager.EXTRA_STATE_IDLE -> "Телефон свободен — активного вызова нет"
            else -> return
        }

        context.getSharedPreferences("recorder_one", Context.MODE_PRIVATE)
            .edit()
            .putString("last_call_status", message)
            .putLong("last_call_event_time", System.currentTimeMillis())
            .apply()
    }
}
