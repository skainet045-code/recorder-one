package com.recorderone

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.telephony.TelephonyCallback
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private var permissionGranted by mutableStateOf(false)
    private var callStatus by mutableStateOf("Статус звонка пока не проверен")

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permissionGranted = granted
            callStatus = if (granted) {
                "Разрешение на чтение состояния телефона получено"
            } else {
                "Разрешение не предоставлено"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
            Text("Прототип проверки возможностей Android")
        }
        item {
            Card(colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PhoneInTalk, contentDescription = null)
                        Spacer(Modifier.height(4.dp))
                        Text("  Телефонные звонки", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(callStatus)
                    Text(
                        "Это приложение пока не записывает телефонные разговоры. " +
                        "Обычное приложение Android не получает гарантированный доступ " +
                        "к голосу обеих сторон звонка."
                    )
                    if (!permissionGranted) {
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onRequestPermission) {
                            Text("Проверить разрешение телефона")
                        }
                    } else {
                        Spacer(Modifier.height(8.dp))
                        Text("Разрешение READ_PHONE_STATE предоставлено.")
                    }
                }
            }
        }
        item {
            Card {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Mic, contentDescription = null)
                        Text("  Запись микрофона", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Будет добавлена отдельным этапом с явным запуском пользователем. " +
                        "Запись микрофона не гарантирует захват голоса собеседника."
                    )
                }
            }
        }
        item {
            Card {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Security, contentDescription = null)
                        Text("  Совместимость и приватность", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Android: " + Build.VERSION.RELEASE)
                    Text("Уровень API: " + Build.VERSION.SDK_INT)
                    Text("Производитель: " + Build.MANUFACTURER)
                    Text("Модель: " + Build.MODEL)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Запись должна быть заметной для пользователя и соответствовать " +
                        "закону и правилам согласия участников разговора."
                    )
                }
            }
        }
    }
}
