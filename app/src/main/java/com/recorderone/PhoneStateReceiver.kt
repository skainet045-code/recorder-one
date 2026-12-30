package com.recorderone

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val prefs = context.getSharedPreferences("recorder_one", Context.MODE_PRIVATE)
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val now = System.currentTimeMillis()
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)

        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                // Some Android versions deliver more than one RINGING broadcast:
                // one may contain no number and a later one may contain it.
                // Keep the original start time and never erase a number with a blank value.
                val edit = prefs.edit()
                if (prefs.getLong("pending_started", 0L) == 0L) {
                    edit.putLong("pending_started", now)
                        .putBoolean("pending_answered", false)
                }
                if (!number.isNullOrBlank()) {
                    edit.putString("pending_number", number)
                } else if (prefs.getLong("pending_started", 0L) == 0L) {
                    edit.putString("pending_number", "")
                }
                edit.putString("last_call_status", "Входящий звонок").apply()
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                if (prefs.getLong("pending_started", 0L) == 0L) {
                    prefs.edit().putLong("pending_started", now).apply()
                }
                prefs.edit()
                    .putBoolean("pending_answered", true)
                    .putString("last_call_status", "Разговор активен")
                    .apply()
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                val started = prefs.getLong("pending_started", 0L)
                if (started > 0L) {
                    val answered = prefs.getBoolean("pending_answered", false)
                    val systemCall = readRecentSystemCall(context, started, now)
                    val screenedAt = prefs.getLong("screened_incoming_time", 0L)
                    val screenedNumber = if (screenedAt >= started - 120000L && screenedAt <= now + 120000L)
                        prefs.getString("screened_incoming_number", "") ?: "" else ""
                    val savedNumber = systemCall?.number?.takeIf { it.isNotBlank() }
                        ?: screenedNumber.takeIf { it.isNotBlank() }
                        ?: (prefs.getString("pending_number", "") ?: "")
                    val displayName = systemCall?.name?.takeIf { it.isNotBlank() }
                        ?: prefs.getString("screened_incoming_name", null)?.takeIf { savedNumber == screenedNumber }
                        ?: lookupContactName(context, savedNumber)
                    val entry = JSONObject().apply {
                        put("number", savedNumber)
                        put("name", displayName ?: "")
                        put("timestamp", started)
                        put("durationSeconds", systemCall?.takeIf { it.type == CallLog.Calls.INCOMING_TYPE && it.duration > 0L }?.duration
                            ?: if (answered) ((now - started) / 1000L).coerceAtLeast(0L) else 0L)
                        // OFFHOOK is authoritative for whether the user answered.
                        // A nearby older call-log row must not mark an answered call missed.
                        put("type", if (answered) "Завершён" else "Пропущен")
                    }
                    val history = try {
                        JSONArray(prefs.getString("call_history", "[]") ?: "[]")
                    } catch (_: Exception) {
                        JSONArray()
                    }
                    // Replace the provisional entry created by CallerScreeningService
                    // instead of adding a duplicate for the same call.
                    val updatedHistory = JSONArray()
                    for (i in 0 until history.length()) {
                        val oldEntry = history.optJSONObject(i)
                        val oldTimestamp = oldEntry?.optLong("timestamp", -1L) ?: -1L
                        val sameIncomingCall = oldEntry != null &&
                            oldEntry.optString("type") == "Входящий" &&
                            oldTimestamp in (started - 120000L)..(now + 120000L) &&
                            (savedNumber.isBlank() || oldEntry.optString("number") == savedNumber)
                        if (!sameIncomingCall) {
                            updatedHistory.put(history.get(i))
                        }
                    }
                    updatedHistory.put(0, entry)
                    val limited = JSONArray()
                    for (i in 0 until minOf(updatedHistory.length(), 100)) limited.put(updatedHistory.get(i))
                    prefs.edit()
                        .putString("call_history", limited.toString())
                        .putString("last_call_status", "Телефон свободен")
                        .remove("pending_number")
                        .remove("pending_started")
                        .remove("pending_answered")
                        .apply()
                } else {
                    prefs.edit().putString("last_call_status", "Телефон свободен").apply()
                }
            }
        }
    }

    private data class SystemCall(val number: String, val name: String, val duration: Long, val type: Int)

    private fun readRecentSystemCall(context: Context, started: Long, ended: Long): SystemCall? {
        if (context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            val columns = arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DURATION, CallLog.Calls.TYPE)
            val selection = CallLog.Calls.DATE + " >= ? AND " + CallLog.Calls.DATE + " <= ?"
            val args = arrayOf((started - 120000L).toString(), (ended + 120000L).toString())
            context.contentResolver.query(CallLog.Calls.CONTENT_URI, columns, selection, args, CallLog.Calls.DATE + " DESC")?.use { cursor ->
                if (cursor.moveToFirst()) SystemCall(cursor.getString(0) ?: "", cursor.getString(1) ?: "", cursor.getLong(2), cursor.getInt(3)) else null
            }
        } catch (_: Exception) { null }
    }
    private fun lookupContactName(context: Context, number: String): String? {
        if (number.isBlank() ||
            context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
        ) return null

        return try {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(number)
            )
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
