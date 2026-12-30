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

class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val prefs = context.getSharedPreferences("recorder_one", Context.MODE_PRIVATE)
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val now = System.currentTimeMillis()
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)

        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                val isNewCall = prefs.getLong("pending_started", 0L) == 0L
                val edit = prefs.edit()
                if (isNewCall) {
                    edit.putLong("pending_started", now)
                        .putBoolean("pending_answered", false)
                        .putString("pending_direction", "INCOMING")
                        .putString("pending_number", "")
                }
                if (!number.isNullOrBlank()) edit.putString("pending_number", number)
                edit.putString("last_call_status", "Входящий звонок").apply()
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                val previousStarted = prefs.getLong("pending_started", 0L)
                val previousDirection = prefs.getString("pending_direction", "") ?: ""
                // A stale incoming marker must not turn a new outgoing attempt into a missed call.
                val staleIncoming = previousDirection == "INCOMING" &&
                    previousStarted > 0L && now - previousStarted > 10 * 60 * 1000L
                if (previousStarted == 0L || staleIncoming) {
                    // OFFHOOK without a recent RINGING event is treated as outgoing.
                    prefs.edit()
                        .putLong("pending_started", now)
                        .putString("pending_direction", "OUTGOING")
                        .putString("pending_number", "")
                        .putBoolean("pending_answered", false)
                        .apply()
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
                    val direction = prefs.getString("pending_direction", "INCOMING") ?: "INCOMING"
                    // Android's call log is authoritative for direction and final outcome.
                    // Do not filter by our provisional direction: that is exactly what can be wrong.
                    val systemCall = readRecentSystemCall(context, started, now)
                    val screenedAt = prefs.getLong("screened_incoming_time", 0L)
                    val screenedNumber = if (direction == "INCOMING" && screenedAt >= started - 120000L && screenedAt <= now + 120000L)
                        prefs.getString("screened_incoming_number", "") ?: "" else ""
                    val savedNumber = systemCall?.number?.takeIf { it.isNotBlank() }
                        ?: screenedNumber.takeIf { it.isNotBlank() }
                        ?: (prefs.getString("pending_number", "") ?: "")
                    val displayName = systemCall?.name?.takeIf { it.isNotBlank() }
                        ?: prefs.getString("screened_incoming_name", null)?.takeIf { direction == "INCOMING" && savedNumber == screenedNumber }
                        ?: lookupContactName(context, savedNumber)
                    val duration = systemCall?.duration?.takeIf { it > 0L }
                        ?: if (answered) ((now - started) / 1000L).coerceAtLeast(0L) else 0L
                    val callType = when (systemCall?.type) {
                        CallLog.Calls.OUTGOING_TYPE -> "Исходящий"
                        CallLog.Calls.INCOMING_TYPE -> "Завершён"
                        CallLog.Calls.MISSED_TYPE -> "Пропущен"
                        CallLog.Calls.REJECTED_TYPE -> "Отклонён"
                        CallLog.Calls.BLOCKED_TYPE -> "Заблокирован"
                        else -> when {
                            direction == "OUTGOING" -> "Исходящий"
                            answered -> "Завершён"
                            else -> "Пропущен"
                        }
                    }
                    val entry = JSONObject().apply {
                        put("number", savedNumber)
                        put("name", displayName ?: "")
                        put("timestamp", started)
                        put("durationSeconds", duration)
                        put("type", callType)
                        systemCall?.let { put("systemCallId", it.id) }
                    }
                    val history = try {
                        JSONArray(prefs.getString("call_history", "[]") ?: "[]")
                    } catch (_: Exception) {
                        JSONArray()
                    }
                    // Prepend the new call without replacing the previous first entry.
                    // JSONArray.put(index, value) replaces an existing item at that index.
                    val updatedHistory = JSONArray().put(entry)
                    for (i in 0 until history.length()) {
                        updatedHistory.put(history.get(i))
                    }
                    val limited = JSONArray()
                    for (i in 0 until minOf(updatedHistory.length(), 100)) limited.put(updatedHistory.get(i))
                    prefs.edit()
                        .putString("call_history", limited.toString())
                        .putString("last_call_status", "Телефон свободен")
                        .remove("pending_number")
                        .remove("pending_started")
                        .remove("pending_answered")
                        .remove("pending_direction")
                        .apply()
                } else {
                    prefs.edit().putString("last_call_status", "Телефон свободен").apply()
                }
            }
        }
    }

    private data class SystemCall(val id: Long, val number: String, val name: String, val duration: Long, val type: Int)

    private fun readRecentSystemCall(context: Context, started: Long, ended: Long): SystemCall? {
        if (context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            val columns = arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DURATION, CallLog.Calls.TYPE, CallLog.Calls.DATE)
            val selection = CallLog.Calls.DATE + " >= ? AND " + CallLog.Calls.DATE + " <= ?"
            val args = arrayOf((started - 120000L).toString(), (ended + 120000L).toString())
            context.contentResolver.query(CallLog.Calls.CONTENT_URI, columns, selection, args, CallLog.Calls.DATE + " DESC")?.use { cursor ->
                var best: SystemCall? = null
                var bestDistance = Long.MAX_VALUE
                while (cursor.moveToNext()) {
                    val timestamp = cursor.getLong(5)
                    val distance = kotlin.math.abs(timestamp - started)
                    if (distance < bestDistance) {
                        bestDistance = distance
                        best = SystemCall(
                            cursor.getLong(0),
                            cursor.getString(1) ?: "",
                            cursor.getString(2) ?: "",
                            cursor.getLong(3),
                            cursor.getInt(4)
                        )
                    }
                }
                best
            }
        } catch (_: Exception) { null }
    }

    private fun lookupContactName(context: Context, number: String): String? {
        if (number.isBlank() ||
            context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
        ) return null
        return try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) { null }
    }
}
