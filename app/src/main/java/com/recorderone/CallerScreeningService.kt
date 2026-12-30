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
            prefs.edit().putString("screened_incoming_number", number)
                .putLong("screened_incoming_time", System.currentTimeMillis()).apply()
            if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                try {
                    val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
                    contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) prefs.edit().putString("screened_incoming_name", cursor.getString(0)).apply()
                    }
                } catch (_: Exception) { }
            }
        }
        val response = CallResponse.Builder().setDisallowCall(false).setRejectCall(false)
            .setSkipCallLog(false).setSkipNotification(false).build()
        respondToCall(details, response)
    }
}