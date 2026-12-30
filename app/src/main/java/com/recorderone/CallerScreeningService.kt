package com.recorderone

import android.net.Uri
import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.content.pm.PackageManager
import android.provider.ContactsContract
import org.json.JSONObject

class CallerScreeningService : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        val direction = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (details.callDirection) {
                Call.Details.DIRECTION_INCOMING -> "INCOMING"
                Call.Details.DIRECTION_OUTGOING -> "OUTGOING"
                else -> ""
            }
        } else {
            "INCOMING"
        }

        // Incoming calls must be answered by the screening service within five seconds.
        // Allow them immediately, before doing any contact lookup or local storage work.
        if (direction == "INCOMING") {
            val response = CallResponse.Builder()
                .setDisallowCall(false)
                .setRejectCall(false)
                .setSkipCallLog(false)
                .setSkipNotification(false)
                .build()
            respondToCall(details, response)
        }

        if (direction.isNotBlank()) {
            val handle: Uri? = details.handle
            val number = if (handle?.scheme == "tel") handle.schemeSpecificPart else ""
            val now = System.currentTimeMillis()
            val prefs = getSharedPreferences("recorder_one", MODE_PRIVATE)
            val oldStarted = prefs.getLong("pending_started", 0L)
            val oldDirection = prefs.getString("pending_direction", "") ?: ""
            // Reuse a marker created moments earlier by PHONE_STATE, so one call
            // produces one journal row regardless of callback order.
            val reuseRecentMarker = oldStarted > 0L &&
                oldDirection == direction &&
                now >= oldStarted &&
                now - oldStarted <= 5_000L
            val started = if (reuseRecentMarker) oldStarted else now
            val savedNumber = number.ifBlank {
                if (reuseRecentMarker) prefs.getString("pending_number", "") ?: "" else ""
            }
            val previousName = if (reuseRecentMarker) {
                prefs.getString("pending_name", "") ?: ""
            } else {
                ""
            }
            val contactName = lookupContactName(savedNumber) ?: previousName
            val label = if (direction == "INCOMING") "Входящий · звонит" else "Исходящий · вызов"

            prefs.edit()
                .putLong("pending_started", started)
                .putString("pending_call_id", started.toString())
                .putString("pending_number", savedNumber)
                .putString("pending_name", contactName)
                .putString("pending_direction", direction)
                .putBoolean("pending_answered", false)
                .putLong("pending_connected_at", 0L)
                .apply()

            CallHistoryStore.upsert(this, JSONObject().apply {
                put("callId", started)
                put("number", savedNumber)
                put("name", contactName)
                put("timestamp", started)
                put("durationSeconds", 0)
                put("type", label)
            })
        }
    }

    private fun lookupContactName(number: String): String? {
        if (number.isBlank() ||
            checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
        ) return null
        return try {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(number)
            )
            contentResolver.query(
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
