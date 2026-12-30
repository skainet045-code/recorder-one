package com.recorderone

import android.net.Uri
import android.telecom.Call
import android.telecom.CallScreeningService
import android.content.pm.PackageManager
import android.provider.ContactsContract

class CallerScreeningService : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        val handle: Uri? = details.handle
        val number = if (handle?.scheme == "tel") handle.schemeSpecificPart else ""
        if (!number.isNullOrBlank()) {
            val prefs = getSharedPreferences("recorder_one", MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val contactName = lookupContactName(number)
            // Save a visible provisional call immediately. This gives the journal
            // a fallback even if the PHONE_STATE broadcast is missed after reboot.
            val provisional = org.json.JSONObject().apply {
                put("number", number)
                put("name", contactName ?: "")
                put("timestamp", now)
                put("durationSeconds", 0)
                put("type", "Входящий")
            }
            val history = try {
                org.json.JSONArray(prefs.getString("call_history", "[]") ?: "[]")
            } catch (_: Exception) {
                org.json.JSONArray()
            }
            history.put(0, provisional)
            val limited = org.json.JSONArray()
            for (i in 0 until minOf(history.length(), 100)) limited.put(history.get(i))
            prefs.edit()
                .putString("screened_incoming_number", number)
                .putLong("screened_incoming_time", now)
                .putLong("pending_started", now)
                .putString("pending_number", number)
                .putString("pending_direction", "INCOMING")
                .putBoolean("pending_answered", false)
                .putString("call_history", limited.toString())
                .apply()
            if (contactName != null) {
                prefs.edit().putString("screened_incoming_name", contactName).apply()
            }
        }
        val response = CallResponse.Builder().setDisallowCall(false).setRejectCall(false)
            .setSkipCallLog(false).setSkipNotification(false).build()
        respondToCall(details, response)
    }

    private fun lookupContactName(number: String): String? {
        if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }
}