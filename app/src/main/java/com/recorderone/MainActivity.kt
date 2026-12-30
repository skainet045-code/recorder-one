package com.recorderone

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.CallLog
import android.app.role.RoleManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CallEntry(val title: String, val details: String)

class MainActivity : ComponentActivity() {
    private var permissionGranted by mutableStateOf(false)
    private var contactsPermissionGranted by mutableStateOf(false)
    private var callLogPermissionGranted by mutableStateOf(false)
    private var callScreeningRoleHeld by mutableStateOf(false)
    private var callStatus by mutableStateOf("Ожидание телефонного события")
    private var callHistory by mutableStateOf(emptyList<CallEntry>())
    private lateinit var telephonyManager: TelephonyManager

    private val phoneStateListener = object : PhoneStateListener() {
        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
            callStatus = when (state) {
                TelephonyManager.CALL_STATE_RINGING -> "Входящий вызов: телефон звонит"
                TelephonyManager.CALL_STATE_OFFHOOK -> "Вызов активен"
                TelephonyManager.CALL_STATE_IDLE -> "Телефон свободен"
                else -> "Состояние вызова изменилось"
            }
        }
    }

    private val callScreeningRoleLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            updateCallScreeningRoleState()
        }

    private val phonePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permissionGranted = granted
            if (granted) startCallStateMonitoring()
        }

    private val contactsPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            contactsPermissionGranted = granted
            refreshCallHistory()
        }

    private val callLogPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            callLogPermissionGranted = granted
            refreshCallHistory()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        telephonyManager = getSystemService(TELEPHONY_SERVICE) as TelephonyManager
        permissionGranted = hasPermission(Manifest.permission.READ_PHONE_STATE)
        contactsPermissionGranted = hasPermission(Manifest.permission.READ_CONTACTS)
        callLogPermissionGranted = hasPermission(Manifest.permission.READ_CALL_LOG)
        updateCallScreeningRoleState()
        refreshCallHistory()

        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    RecorderHome(
                        permissionGranted = permissionGranted,
                        contactsPermissionGranted = contactsPermissionGranted,
                        callLogPermissionGranted = callLogPermissionGranted,
                        callScreeningRoleHeld = callScreeningRoleHeld,
                        showCallLogPermissionOption = android.os.Build.VERSION.SDK_INT < 29,
                        callStatus = callStatus,
                        callHistory = callHistory,
                        onEnableCallScreeningRole = { requestCallScreeningRole() },
                        onRequestPhonePermission = {
                            phonePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
                        },
                        onRequestContactsPermission = {
                            contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                        },
                        onRequestCallLogPermission = {
                            callLogPermissionLauncher.launch(Manifest.permission.READ_CALL_LOG)
                        }
                    )
                }
            }
        }
    }

    private fun updateCallScreeningRoleState() {
        callScreeningRoleHeld = if (android.os.Build.VERSION.SDK_INT >= 29) {
            val roleManager = getSystemService(RoleManager::class.java)
            roleManager?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
        } else false
    }

    private fun requestCallScreeningRole() {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        val roleManager = getSystemService(RoleManager::class.java) ?: return
        if (roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
            !roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        ) {
            callScreeningRoleLauncher.launch(roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
        }
    }

    private fun hasPermission(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    override fun onResume() {
        super.onResume()
        permissionGranted = hasPermission(Manifest.permission.READ_PHONE_STATE)
        contactsPermissionGranted = hasPermission(Manifest.permission.READ_CONTACTS)
        callLogPermissionGranted = hasPermission(Manifest.permission.READ_CALL_LOG)
        updateCallScreeningRoleState()
        refreshCallHistory()
        if (permissionGranted) startCallStateMonitoring()
    }

    // Reconcile the app journal with Android's own call log whenever the app opens.
    // This is a fallback for devices that do not deliver PHONE_STATE broadcasts
    // reliably to background receivers.
    private fun syncSystemCallLog() {
        if (!hasPermission(Manifest.permission.READ_CALL_LOG)) return
        try {
            val prefs = getSharedPreferences("recorder_one", MODE_PRIVATE)
            val existing = JSONArray(prefs.getString("call_history", "[]") ?: "[]")
            val merged = mutableListOf<JSONObject>()
            for (i in 0 until existing.length()) {
                existing.optJSONObject(i)?.let { merged.add(it) }
            }

            val columns = arrayOf(
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION,
                CallLog.Calls.TYPE
            )
            contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                columns,
                null,
                null,
                CallLog.Calls.DATE + " DESC"
            )?.use { cursor ->
                val numberIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
                val nameIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
                val dateIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.DATE)
                val durationIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.DURATION)
                val typeIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.TYPE)
                var count = 0
                while (cursor.moveToNext() && count < 100) {
                    val number = cursor.getString(numberIndex) ?: ""
                    val name = cursor.getString(nameIndex) ?: ""
                    val timestamp = cursor.getLong(dateIndex)
                    val duration = cursor.getLong(durationIndex)
                    val systemType = cursor.getInt(typeIndex)
                    val label = when (systemType) {
                        CallLog.Calls.INCOMING_TYPE -> "Завершён"
                        CallLog.Calls.MISSED_TYPE -> "Пропущен"
                        CallLog.Calls.OUTGOING_TYPE -> "Исходящий"
                        CallLog.Calls.REJECTED_TYPE -> "Отклонён"
                        CallLog.Calls.BLOCKED_TYPE -> "Заблокирован"
                        else -> null
                    } ?: continue

                    val entry = JSONObject().apply {
                        put("number", number)
                        put("name", name)
                        put("timestamp", timestamp)
                        put("durationSeconds", duration)
                        put("type", label)
                    }
                    val duplicateIndex = merged.indexOfFirst { old ->
                        val oldType = old.optString("type")
                        val sameDirection = when (systemType) {
                            CallLog.Calls.INCOMING_TYPE, CallLog.Calls.MISSED_TYPE ->
                                oldType == "Входящий" || oldType == "Завершён" || oldType == "Пропущен"
                            CallLog.Calls.OUTGOING_TYPE -> oldType == "Исходящий"
                            else -> oldType == label
                        }
                        val oldNumber = old.optString("number")
                        sameDirection && number.isNotBlank() && oldNumber == number &&
                            kotlin.math.abs(old.optLong("timestamp") - timestamp) <= 120000L
                    }
                    if (duplicateIndex >= 0) merged.removeAt(duplicateIndex)
                    merged.add(entry)
                    count++
                }
            }

            merged.sortByDescending { it.optLong("timestamp") }
            val result = JSONArray()
            for (entry in merged.take(100)) result.put(entry)
            prefs.edit().putString("call_history", result.toString()).apply()
        } catch (_: Exception) {
            // Keep the existing in-app journal if Android denies call-log access.
        }
    }

    private fun refreshCallHistory() {
        syncSystemCallLog()
        val raw = getSharedPreferences("recorder_one", MODE_PRIVATE)
            .getString("call_history", "[]") ?: "[]"
        val result = mutableListOf<CallEntry>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val number = item.optString("number")
                val name = item.optString("name")
                val title = name.ifBlank { number.ifBlank { "Номер не определён" } }
                val time = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
                    .format(Date(item.optLong("timestamp")))
                val duration = item.optLong("durationSeconds")
                val durationText = if (duration > 0) "%d:%02d".format(duration / 60, duration % 60)
                    else "без ответа"
                val type = item.optString("type", "Звонок")
                result.add(CallEntry(title, "$type · $time · $durationText"))
            }
        } catch (_: Exception) { }
        callHistory = result
    }

    @Suppress("DEPRECATION")
    private fun startCallStateMonitoring() {
        if (!hasPermission(Manifest.permission.READ_PHONE_STATE)) return
        try {
            telephonyManager.listen(phoneStateListener, PhoneStateListener.LISTEN_CALL_STATE)
            callStatus = "Мониторинг состояния звонков включён"
        } catch (_: Exception) {
            callStatus = "Не удалось включить мониторинг звонков"
        }
    }

    @Suppress("DEPRECATION")
    override fun onPause() {
        try {
            telephonyManager.listen(phoneStateListener, PhoneStateListener.LISTEN_NONE)
        } catch (_: Exception) { }
        super.onPause()
    }
}

@Composable
private fun RecorderHome(
    permissionGranted: Boolean,
    contactsPermissionGranted: Boolean,
    callLogPermissionGranted: Boolean,
    callScreeningRoleHeld: Boolean,
    showCallLogPermissionOption: Boolean,
    callStatus: String,
    callHistory: List<CallEntry>,
    onEnableCallScreeningRole: () -> Unit,
    onRequestPhonePermission: () -> Unit,
    onRequestContactsPermission: () -> Unit,
    onRequestCallLogPermission: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text("RECORDER ONE", style = MaterialTheme.typography.headlineMedium)
            Text("Журнал телефонных звонков")
        }
        item {
            Card(colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PhoneInTalk, contentDescription = null)
                        Text("  Состояние звонка", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(callStatus)
                    if (!permissionGranted) {
                        Button(onClick = onRequestPhonePermission) {
                            Text("Разрешить доступ к телефону")
                        }
                    } else {
                        Text("Доступ к состоянию телефона предоставлен.")
                    }
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        if (!callScreeningRoleHeld) {
                            Button(onClick = onEnableCallScreeningRole) {
                                Text("Включить определение номера")
                            }
                            Text("Android попросит назначить Recorder One приложением для проверки звонков. Это может заменить другое приложение с такой ролью.")
                        } else {
                            Text("Роль проверки звонков включена.")
                        }
                    }
                    if (!contactsPermissionGranted) {
                        Button(onClick = onRequestContactsPermission) {
                            Text("Разрешить имена из контактов")
                        }
                    } else {
                        Text("Доступ к именам контактов предоставлен.")
                    }
                    if (showCallLogPermissionOption && !callLogPermissionGranted) {
                        Button(onClick = onRequestCallLogPermission) {
                            Text("Разрешить доступ к журналу вызовов")
                        }
                        Text("Дополнительный способ определения номера для Android 8 и 9.")
                    } else if (showCallLogPermissionOption && callLogPermissionGranted) {
                        Text("Доступ к системному журналу вызовов предоставлен.")
                    } else {
                        Text("На Android 10 и новее определение номера через системную службу доступно после включения роли проверки звонков.")
                    }
                }
            }
        }
        item {
            Card {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Mic, contentDescription = null)
                        Text("  Запись звука", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Запись разговоров пока не включена. Журнал звонков и аудиозаписи будут связываться отдельно.")
                }
            }
        }
        item {
            Text("Последние звонки", style = MaterialTheme.typography.titleLarge)
        }
        if (callHistory.isEmpty()) {
            item { Text("Здесь появятся звонки после проверки на устройстве.") }
        } else {
            items(callHistory) { entry ->
                Card {
                    Column(Modifier.padding(14.dp)) {
                        Text(entry.title, style = MaterialTheme.typography.titleMedium)
                        Text(entry.details, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            Card {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Security, contentDescription = null)
                        Text("  Устройство", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Android: ${android.os.Build.VERSION.RELEASE}")
                    Text("Уровень API: ${android.os.Build.VERSION.SDK_INT}")
                    Text("Производитель: ${android.os.Build.MANUFACTURER}")
                    Text("Модель: ${android.os.Build.MODEL}")
                    Text("Номер может быть недоступен из-за ограничений Android и прошивки.")
                }
            }
        }
    }
}
