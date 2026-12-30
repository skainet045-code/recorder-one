package com.recorderone

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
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

class MainActivity : ComponentActivity() {
    private var permissionGranted by mutableStateOf(false)
    private var callStatus by mutableStateOf("Ожидание телефонного события")
    private lateinit var telephonyManager: TelephonyManager

    private val phoneStateListener = object : PhoneStateListener() {
        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
            callStatus = when (state) {
                TelephonyManager.CALL_STATE_RINGING -> "Входящий вызов: телефон звонит"
                TelephonyManager.CALL_STATE_OFFHOOK -> "Вызов активен (разговор или набор номера)"
                TelephonyManager.CALL_STATE_IDLE -> "Телефон свободен — активного вызова нет"
                else -> "Состояние вызова изменилось"
            }
        }
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permissionGranted = granted
            callStatus = if (granted) {
                "Разрешение получено. Ожидание телефонного события"
            } else {
                "Нет разрешения на чтение состояния телефона"
            }
            if (granted) startCallStateMonitoring()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        telephonyManager = getSystemService(TELEPHONY_SERVICE) as TelephonyManager
        callStatus = getSharedPreferences("recorder_one", MODE_PRIVATE)
            .getString("last_call_status", callStatus) ?: callStatus
        permissionGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    RecorderHome(
                        permissionGranted = permissionGranted,
                        callStatus = callStatus,
                        onRequestPermission = {
                            permissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        callStatus = getSharedPreferences("recorder_one", MODE_PRIVATE)
            .getString("last_call_status", callStatus) ?: callStatus
        permissionGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (permissionGranted) startCallStateMonitoring()
    }

    @Suppress("DEPRECATION")
    private fun startCallStateMonitoring() {
        if (ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_PHONE_STATE
            ) != PackageManager.PERMISSION_GRANTED
        ) return
        try {
            telephonyManager.listen(phoneStateListener, PhoneStateListener.LISTEN_CALL_STATE)
            callStatus = "Мониторинг включён. Можно пользоваться телефоном как обычно."
        } catch (_: SecurityException) {
            callStatus = "Android не разрешил получать состояние звонка"
        } catch (_: Exception) {
            callStatus = "Не удалось включить мониторинг звонков на этом устройстве"
        }
    }

    @Suppress("DEPRECATION")
    override fun onPause() {
        try {
            telephonyManager.listen(phoneStateListener, PhoneStateListener.LISTEN_NONE)
        } catch (_: Exception) {
            // Best-effort cleanup when the screen is no longer active.
        }
        super.onPause()
    }
}

@Composable
private fun RecorderHome(
    permissionGranted: Boolean,
    callStatus: String,
    onRequestPermission: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text("RECORDER ONE", style = MaterialTheme.typography.headlineMedium)
            Text("Проверка состояния телефонных звонков")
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
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = onRequestPermission) {
                            Text("Разрешить доступ к телефону")
                        }
                    } else {
                        Text("Разрешение READ_PHONE_STATE предоставлено.")
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Приложение проверяет только состояние вызова. " +
                        "Оно не записывает разговор и не получает гарантированный доступ " +
                        "к голосу собеседника."
                    )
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
                    Text(
                        "Запись будет отдельной функцией с явным запуском и уведомлением. " +
                        "Доступ к микрофону сам по себе не гарантирует запись обеих сторон."
                    )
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
                    Spacer(Modifier.height(8.dp))
                    Text("Запись разговоров должна быть заметной и соответствовать требованиям согласия участников.")
                }
            }
        }
    }
}