package com.recorderone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject
import androidx.documentfile.provider.DocumentFile

class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val prefs = context.getSharedPreferences("recorder_one", Context.MODE_PRIVATE)
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val now = System.currentTimeMillis()
        val broadcastNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER) ?: ""

        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                val oldStarted = prefs.getLong("pending_started", 0L)
                val oldDirection = prefs.getString("pending_direction", "") ?: ""
                val reuseRecentMarker = oldStarted > 0L &&
                    oldDirection == "INCOMING" &&
                    now >= oldStarted &&
                    now - oldStarted <= 5_000L
                val started = if (reuseRecentMarker) oldStarted else now
                val number = broadcastNumber.ifBlank {
                    if (reuseRecentMarker) prefs.getString("pending_number", "") ?: "" else ""
                }
                val name = (if (number.isNotBlank()) lookupContactName(context, number) else null)
                    ?: if (reuseRecentMarker) prefs.getString("pending_name", "") else ""
                    ?: ""

                prefs.edit()
                    .putLong("pending_started", started)
                    .putString("pending_call_id", started.toString())
                    .putString("pending_direction", "INCOMING")
                    .putString("pending_number", number)
                    .putString("pending_name", name)
                    .putBoolean("pending_answered", false)
                    .putLong("pending_connected_at", 0L)
                    .putString("last_call_status", "Входящий звонок")
                    .apply()

                CallHistoryStore.upsert(context, JSONObject().apply {
                    put("callId", started)
                    put("number", number)
                    put("name", name)
                    put("timestamp", started)
                    put("durationSeconds", 0)
                    put("type", "Входящий · звонит")
                })
            }

            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                val oldStarted = prefs.getLong("pending_started", 0L)
                val oldDirection = prefs.getString("pending_direction", "") ?: ""
                val staleMarker = oldStarted > 0L &&
                    (now < oldStarted || now - oldStarted > 10 * 60 * 1000L)
                val started = if (oldStarted == 0L || staleMarker) now else oldStarted
                val direction = if (oldStarted == 0L || staleMarker) "OUTGOING" else oldDirection.ifBlank { "OUTGOING" }
                val number = prefs.getString("pending_number", "") ?: ""
                val name = prefs.getString("pending_name", "") ?: ""
                val wasAnswered = prefs.getBoolean("pending_answered", false)
                val connectedAt = prefs.getLong("pending_connected_at", 0L)
                // OFFHOOK confirms an incoming call was answered. For outgoing calls
                // it can mean only that dialing has started, not that the person answered.
                val incomingAnswered = direction == "INCOMING"
                val finalConnectedAt = if (incomingAnswered && !wasAnswered) now else connectedAt

                prefs.edit()
                    .putLong("pending_started", started)
                    .putString("pending_call_id", started.toString())
                    .putString("pending_direction", direction)
                    .putString("pending_number", number)
                    .putString("pending_name", name)
                    .putBoolean("pending_answered", wasAnswered || incomingAnswered)
                    .putLong("pending_connected_at", finalConnectedAt)
                    .putString("last_call_status", "Вызов выполняется или активен")
                    .apply()

                CallHistoryStore.upsert(context, JSONObject().apply {
                    put("callId", started)
                    put("number", number)
                    put("name", name)
                    put("timestamp", started)
                    put("durationSeconds", 0)
                    put("type", if (direction == "INCOMING") "Принят" else "Исходящий · вызов")
                })
            }

            TelephonyManager.EXTRA_STATE_IDLE -> {
                val started = prefs.getLong("pending_started", 0L)
                if (started > 0L) {
                    val direction = prefs.getString("pending_direction", "INCOMING") ?: "INCOMING"
                    val incomingAnswered = direction == "INCOMING" &&
                        prefs.getBoolean("pending_answered", false)
                    val connectedAt = prefs.getLong("pending_connected_at", 0L)
                    // For outgoing calls Android does not expose the exact answer time
                    // without restricted call-log access. Store elapsed call time (dialing
                    // plus any conversation) and label it as approximate in the UI.
                    val duration = when {
                        incomingAnswered && connectedAt > 0L && now >= connectedAt ->
                            (now - connectedAt) / 1000L
                        direction == "OUTGOING" && now >= started ->
                            (now - started) / 1000L
                        else -> 0L
                    }
                    val number = prefs.getString("pending_number", "") ?: ""
                    val savedName = prefs.getString("pending_name", "") ?: ""
                    val name = savedName.ifBlank { lookupContactName(context, number) ?: "" }
                    val type = when {
                        direction == "OUTGOING" -> "Исходящий"
                        incomingAnswered -> "Принят"
                        else -> "Пропущен"
                    }

                    CallHistoryStore.upsert(context, JSONObject().apply {
                        put("callId", started)
                        put("number", number)
                        put("name", name)
                        put("timestamp", started)
                        put("durationSeconds", duration)
                        put("type", type)
                    })
                    prefs.edit()
                        .putString("last_call_status", "Телефон свободен")
                        .remove("pending_number")
                        .remove("pending_name")
                        .remove("pending_started")
                        .remove("pending_call_id")
                        .remove("pending_answered")
                        .remove("pending_direction")
                        .remove("pending_connected_at")
                        .apply()
                } else {
                    prefs.edit().putString("last_call_status", "Телефон свободен").apply()
                }
            }
        }
    }

    private fun lookupContactName(context: Context, number: String): String? {
        if (number.isBlank() ||
            context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
        ) return null
        return try {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(number)
            )
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }
}

internal object CallHistoryStore {
    fun upsert(context: Context, entry: JSONObject) {
        val prefs = context.getSharedPreferences("recorder_one", Context.MODE_PRIVATE)
        val history = try {
            JSONArray(prefs.getString("call_history", "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        val callId = entry.optLong("callId", 0L)
        val rebuilt = JSONArray()
        var replaced = false

        for (i in 0 until history.length()) {
            val oldEntry = history.optJSONObject(i) ?: continue
            if (callId != 0L && oldEntry.optLong("callId", -1L) == callId) {
                if (!replaced) {
                    rebuilt.put(entry)
                    replaced = true
                }
            } else {
                rebuilt.put(oldEntry)
            }
        }

        val ordered = if (replaced) {
            rebuilt
        } else {
            JSONArray().apply {
                put(entry)
                for (i in 0 until rebuilt.length()) put(rebuilt.get(i))
            }
        }

        val limited = JSONArray()
        for (i in 0 until minOf(ordered.length(), 100)) {
            limited.put(ordered.get(i))
        }
        prefs.edit().putString("call_history", limited.toString()).apply()
        writeAutomaticBackup(context, limited)
    }

    private fun writeAutomaticBackup(context: Context, history: JSONArray) {
        val prefs = context.getSharedPreferences("recorder_one", Context.MODE_PRIVATE)
        val savedTree = prefs.getString("backup_tree_uri", null) ?: return
        try {
            val treeUri = Uri.parse(savedTree)
            val folder = DocumentFile.fromTreeUri(context, treeUri)
                ?: throw IllegalStateException("Папка автокопии недоступна")
            var file = folder.findFile("recorder-one-auto-backup.json")
            if (file == null) file = folder.createFile("application/json", "recorder-one-auto-backup.json")
            val target = file ?: throw IllegalStateException("Не удалось создать файл")
            val backup = JSONObject().apply {
                put("format", "recorder-one-call-history")
                put("version", 1)
                put("exportedAt", System.currentTimeMillis())
                put("callHistory", history)
            }
            context.contentResolver.openOutputStream(target.uri, "wt")?.use { output ->
                output.write(backup.toString(2).toByteArray(Charsets.UTF_8))
                output.flush()
            } ?: throw IllegalStateException("Не удалось записать файл")
            prefs.edit()
                .putLong("auto_backup_last_saved", System.currentTimeMillis())
                .putString("auto_backup_status", "Автокопия обновлена")
                .apply()
        } catch (e: Exception) {
            prefs.edit()
                .putString("auto_backup_status", "Ошибка автокопии: ${e.message ?: e.javaClass.simpleName}")
                .apply()
        }
    }
}
