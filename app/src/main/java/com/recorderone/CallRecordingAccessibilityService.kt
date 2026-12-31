package com.recorderone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.view.accessibility.AccessibilityEvent
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor

/**
 * Experimental standard-quality call capture.
 * AudioSource.VOICE_RECOGNITION records the microphone, not the protected call stream.
 */
class CallRecordingAccessibilityService : AccessibilityService() {
    private lateinit var telephony: TelephonyManager
    private var recorder: MediaRecorder? = null
    private var outputUri: Uri? = null
    private var outputFile: File? = null
    private var outputDescriptor: android.os.ParcelFileDescriptor? = null
    private var legacyListener: PhoneStateListener? = null
    private var modernCallback: TelephonyCallback? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = 0
            notificationTimeout = 100
        }
        telephony = getSystemService(TELEPHONY_SERVICE) as TelephonyManager
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) = handleCallState(state)
                }
                modernCallback = callback
                telephony.registerTelephonyCallback(mainExecutor, callback)
                handleCallState(telephony.callState)
            } else {
                @Suppress("DEPRECATION")
                val listener = object : PhoneStateListener() {
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                        handleCallState(state)
                    }
                }
                legacyListener = listener
                @Suppress("DEPRECATION")
                telephony.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                handleCallState(telephony.callState)
            }
            getSharedPreferences("recorder_one", MODE_PRIVATE).edit()
                .putString("recording_engine_status", "Служба записи включена; ожидает звонка")
                .apply()
        } catch (e: Exception) {
            saveStatus("Не удалось запустить мониторинг: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun handleCallState(state: Int) {
        when (state) {
            TelephonyManager.CALL_STATE_OFFHOOK -> startRecording()
            TelephonyManager.CALL_STATE_IDLE -> stopRecording()
        }
    }

    @Suppress("DEPRECATION")
    private fun createRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()

    private fun startRecording() {
        if (recorder != null) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            saveStatus("Нет разрешения на микрофон")
            return
        }
        try {
            createNotificationChannel()
            val notification = Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("RECORDER ONE")
                .setContentText("Идёт экспериментальная запись разговора")
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }

            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val displayName = "Call_${stamp}.m4a"
            val mediaRecorder = createRecorder()
            recorder = mediaRecorder
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Recorder One")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Не удалось создать аудиофайл")
                outputUri = uri
                outputDescriptor = contentResolver.openFileDescriptor(uri, "w")
                    ?: throw IllegalStateException("Не удалось открыть аудиофайл")
                mediaRecorder.setOutputFile(outputDescriptor!!.fileDescriptor)
            } else {
                val dir = File(getExternalFilesDir(Environment.DIRECTORY_MUSIC), "Recorder One")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, displayName)
                outputFile = file
                mediaRecorder.setOutputFile(file.absolutePath)
            }
            mediaRecorder.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mediaRecorder.setAudioSamplingRate(44100)
            mediaRecorder.setAudioEncodingBitRate(128000)
            mediaRecorder.prepare()
            mediaRecorder.start()
            saveStatus("Идёт запись с микрофона: $displayName")
        } catch (e: Exception) {
            try { recorder?.release() } catch (_: Exception) { }
            recorder = null
            try { outputDescriptor?.close() } catch (_: Exception) { }
            outputDescriptor = null
            outputUri?.let { try { contentResolver.delete(it, null, null) } catch (_: Exception) { } }
            outputUri = null
            saveStatus("Запись не запустилась: ${e.message ?: e.javaClass.simpleName}")
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    private fun stopRecording() {
        val active = recorder ?: return
        try {
            active.stop()
            saveStatus("Запись разговора сохранена")
        } catch (e: Exception) {
            saveStatus("Файл не сохранён: ${e.message ?: e.javaClass.simpleName}")
            outputUri?.let { try { contentResolver.delete(it, null, null) } catch (_: Exception) { } }
            outputFile?.delete()
        } finally {
            try { active.reset() } catch (_: Exception) { }
            try { active.release() } catch (_: Exception) { }
            recorder = null
            try { outputDescriptor?.close() } catch (_: Exception) { }
            outputDescriptor = null
            outputUri?.let { uri ->
                try {
                    val values = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                    contentResolver.update(uri, values, null, null)
                } catch (_: Exception) { }
            }
            outputUri = null
            outputFile?.let { file ->
                try {
                    android.media.MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf("audio/mp4"), null)
                } catch (_: Exception) { }
            }
            outputFile = null
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Запись звонков", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
    }

    private fun saveStatus(status: String) {
        getSharedPreferences("recorder_one", MODE_PRIVATE).edit()
            .putString("recording_engine_status", status)
            .apply()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No screen text or window content is read.
    }

    override fun onInterrupt() {
        stopRecording()
    }

    override fun onDestroy() {
        stopRecording()
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                modernCallback?.let { telephony.unregisterTelephonyCallback(it) }
            } else {
                @Suppress("DEPRECATION")
                legacyListener?.let { telephony.listen(it, PhoneStateListener.LISTEN_NONE) }
            }
        } catch (_: Exception) { }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "recorder_one_call_recording"
        private const val NOTIFICATION_ID = 4107
    }
}
