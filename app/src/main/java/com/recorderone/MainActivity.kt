package com.recorderone

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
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
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.OutlinedTextField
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

data class CallEntry(val callId: Long, val title: String, val details: String, val note: String)

class MainActivity : ComponentActivity() {
    private var permissionGranted by mutableStateOf(false)
    private var contactsPermissionGranted by mutableStateOf(false)
    private var callScreeningRoleHeld by mutableStateOf(false)
    private var callStatus by mutableStateOf("Ожидание телефонного события")
    private var callHistory by mutableStateOf(emptyList<CallEntry>())
    private lateinit var telephonyManager: TelephonyManager

    private val phoneStateListener = object : PhoneStateListener() {
        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
            callStatus = when (state) {
                TelephonyManager.CALL_STATE_RINGING -> "Входящий вызов: телефон звонит"
                TelephonyManager.CALL_STATE_OFFHOOK -> "Вызов выполняется или активен"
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        telephonyManager = getSystemService(TELEPHONY_SERVICE) as TelephonyManager
        permissionGranted = hasPermission(Manifest.permission.READ_PHONE_STATE)
        contactsPermissionGranted = hasPermission(Manifest.permission.READ_CONTACTS)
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
                        callScreeningRoleHeld = callScreeningRoleHeld,
                        callStatus = callStatus,
                        callHistory = callHistory,
                        onSaveNote = { callId, note -> saveCallNote(callId, note) },
                        onEnableCallScreeningRole = { requestCallScreeningRole() },
                        onRequestPhonePermission = {
                            phonePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
                        },
                        onRequestContactsPermission = {
                            contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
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
        updateCallScreeningRoleState()
        refreshCallHistory()
        if (permissionGranted) startCallStateMonitoring()
    }

    private fun saveCallNote(callId: Long, note: String) {
        val prefs = getSharedPreferences("recorder_one", MODE_PRIVATE)
        val notes = try { JSONObject(prefs.getString("call_notes", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        if (note.isBlank()) notes.remove(callId.toString()) else notes.put(callId.toString(), note)
        prefs.edit().putString("call_notes", notes.toString()).apply()
        refreshCallHistory()
    }

    private fun refreshCallHistory() {
        val prefs = getSharedPreferences("recorder_one", MODE_PRIVATE)
        val notes = try { JSONObject(prefs.getString("call_notes", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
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
                val type = item.optString("type", "Звонок")
                val durationText = if (duration > 0L) {
                    val formatted = "%d:%02d".format(duration / 60, duration % 60)
                    if (type == "Исходящий") "время вызова ~$formatted" else "разговор $formatted"
                } else {
                    when (type) {
                        "Пропущен" -> "без разговора"
                        "Исходящий" -> "время вызова не определено"
                        "Входящий · звонит", "Исходящий · вызов" -> "ожидает завершения"
                        else -> "длительность не определена"
                    }
                }
                val displayType = if (type == "Принят") "Входящий" else type
                val callId = item.optLong("callId", item.optLong("timestamp"))
                result.add(CallEntry(callId, title, displayType + " · " + time + " · " + durationText, notes.optString(callId.toString(), "")))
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
    callScreeningRoleHeld: Boolean,
    callStatus: String,
    callHistory: List<CallEntry>,
    onSaveNote: (Long, String) -> Unit,
    onEnableCallScreeningRole: () -> Unit,
    onRequestPhonePermission: () -> Unit,
    onRequestContactsPermission: () -> Unit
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
                            Text("Нужно выбрать Recorder One для проверки звонков. Это не заменяет Samsung «Телефон» по умолчанию.")
                        } else {
                            Text("Роль проверки звонков включена. Samsung «Телефон» остаётся основным приложением.")
                        }
                    }
                    if (!contactsPermissionGranted) {
                        Button(onClick = onRequestContactsPermission) {
                            Text("Разрешить доступ к контактам")
                        }
                        Text("Это нужно, чтобы Android передавал приложению также звонки с сохранённых номеров.")
                    } else {
                        Text("Доступ к контактам предоставлен.")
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
            Text("Записи сохраняются внутри RECORDER ONE по событиям Android. Доступ к системному журналу вызовов не требуется.")
            if (!callScreeningRoleHeld && android.os.Build.VERSION.SDK_INT >= 29) {
                Text("Включите определение номера, чтобы Android передавал приложению номера новых звонков.")
            }
        }
        if (callHistory.isEmpty()) {
            item { Text("Здесь появятся звонки после проверки на устройстве.") }
        } else {
            items(callHistory) { entry ->
                CallHistoryCard(entry = entry, onSaveNote = onSaveNote)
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
                    Text("Android: " + android.os.Build.VERSION.RELEASE)
                    Text("Уровень API: " + android.os.Build.VERSION.SDK_INT)
                    Text("Производитель: " + android.os.Build.MANUFACTURER)
                    Text("Модель: " + android.os.Build.MODEL)
                    Text("Скрытые номера и некоторые типы вызовов Android может не передавать сторонним приложениям.")
                }
            }
        }
    }
}


@Composable
private fun CallHistoryCard(entry: CallEntry, onSaveNote: (Long, String) -> Unit) {
    var note by androidx.compose.runtime.remember(entry.callId, entry.note) {
        mutableStateOf(entry.note)
    }
    Card {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium)
            Text(entry.details, style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Заметка к звонку") },
                placeholder = { Text("О чём договорились, кому перезвонить…") },
                minLines = 2
            )
            Button(onClick = { onSaveNote(entry.callId, note) }) {
                Text("Сохранить заметку")
            }
        }
    }
}
