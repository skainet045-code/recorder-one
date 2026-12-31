package com.recorderone

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.content.Intent
import android.provider.Settings
import android.net.Uri
import android.provider.MediaStore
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
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CallEntry(val title: String, val details: String)
data class AudioEntry(val id: Long, val title: String, val details: String, val uri: Uri)

class MainActivity : ComponentActivity() {
    private var permissionGranted by mutableStateOf(false)
    private var contactsPermissionGranted by mutableStateOf(false)
    private var callScreeningRoleHeld by mutableStateOf(false)
    private var callStatus by mutableStateOf("Ожидание телефонного события")
    private var callHistory by mutableStateOf(emptyList<CallEntry>())
    private var audioPermissionGranted by mutableStateOf(false)
    private var microphonePermissionGranted by mutableStateOf(false)
    private var audioEntries by mutableStateOf(emptyList<AudioEntry>())
    private var audioLibraryStatus by mutableStateOf("Библиотека ещё не проверялась")
    private var recordingFolderUri by mutableStateOf<Uri?>(null)
    private var recordingFolderName by mutableStateOf("Папка не выбрана")
    private var backupStatus by mutableStateOf("Резервная копия журнала ещё не создавалась")
    private var backupFolderUri by mutableStateOf<Uri?>(null)
    private var backupFolderName by mutableStateOf("Папка автокопии не выбрана")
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

    private val microphonePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            microphonePermissionGranted = granted
            if (granted) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            audioPermissionGranted = granted
            if (granted) refreshAudioLibrary()
        }

    private val exportBackupLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) exportCallHistoryBackup(uri)
        }

    private val importBackupLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importCallHistoryBackup(uri)
        }

    private val backupFolderLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val treeUri = result.data?.data
                if (treeUri != null) {
                    try {
                        val flags = result.data?.flags ?: 0
                        contentResolver.takePersistableUriPermission(
                            treeUri,
                            flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        )
                        backupFolderUri = treeUri
                        backupFolderName = DocumentFile.fromTreeUri(this, treeUri)?.name ?: "Выбранная папка"
                        getSharedPreferences("recorder_one", MODE_PRIVATE).edit()
                            .putString("backup_tree_uri", treeUri.toString()).apply()
                        writeAutomaticBackup(treeUri)
                        backupStatus = "Автокопирование включено. Последняя копия сохранена."
                    } catch (e: Exception) {
                        backupStatus = "Не удалось выбрать папку: ${e.message ?: e.javaClass.simpleName}"
                    }
                }
            }
        }

    private val recordingFolderLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val treeUri = result.data?.data
                if (treeUri != null) {
                    try {
                        contentResolver.takePersistableUriPermission(
                            treeUri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                        recordingFolderUri = treeUri
                        recordingFolderName = DocumentFile.fromTreeUri(this, treeUri)?.name ?: "Выбранная папка"
                        getSharedPreferences("recorder_one", MODE_PRIVATE)
                            .edit().putString("recordings_tree_uri", treeUri.toString()).apply()
                        loadRecordingFolder(treeUri)
                    } catch (e: Exception) {
                        audioLibraryStatus = "Не удалось открыть папку: ${e.message ?: e.javaClass.simpleName}"
                    }
                }
            }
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
        audioPermissionGranted = hasPermission(audioReadPermission())
        microphonePermissionGranted = hasPermission(Manifest.permission.RECORD_AUDIO)
        updateCallScreeningRoleState()
        refreshCallHistory()
        if (audioPermissionGranted) refreshAudioLibrary()
        getSharedPreferences("recorder_one", MODE_PRIVATE)
            .getString("backup_tree_uri", null)?.let { savedUri ->
                try {
                    backupFolderUri = Uri.parse(savedUri)
                    backupFolderName = DocumentFile.fromTreeUri(this, backupFolderUri!!)?.name ?: "Выбранная папка"
                    writeAutomaticBackup(backupFolderUri!!)
                } catch (_: Exception) {
                    backupStatus = "Папка автокопии недоступна. Выберите её заново."
                }
            }
        getSharedPreferences("recorder_one", MODE_PRIVATE)
            .getString("recordings_tree_uri", null)?.let { savedUri ->
                try {
                    recordingFolderUri = Uri.parse(savedUri)
                    recordingFolderName = DocumentFile.fromTreeUri(this, recordingFolderUri!!)?.name ?: "Выбранная папка"
                    loadRecordingFolder(recordingFolderUri!!)
                } catch (_: Exception) {
                    audioLibraryStatus = "Сохранённая папка недоступна. Выберите её заново."
                }
            }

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
                        audioPermissionGranted = audioPermissionGranted,
                        microphonePermissionGranted = microphonePermissionGranted,
                        onEnableAutomaticRecording = { enableAutomaticRecording() },
                        audioEntries = audioEntries,
                        audioLibraryStatus = audioLibraryStatus,
                        recordingFolderName = recordingFolderName,
                        backupStatus = backupStatus,
                        backupFolderName = backupFolderName,
                        onChooseBackupFolder = { chooseBackupFolder() },
                        onExportBackup = { exportBackupLauncher.launch("recorder-one-call-history-backup.json") },
                        onImportBackup = { importBackupLauncher.launch(arrayOf("application/json", "text/*")) },
                        onEnableCallScreeningRole = { requestCallScreeningRole() },
                        onRequestPhonePermission = {
                            phonePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
                        },
                        onRequestAudioPermission = {
                            audioPermissionLauncher.launch(audioReadPermission())
                        },
                        onRefreshAudioLibrary = { refreshAudioLibraryOrFolder() },
                        onChooseRecordingFolder = { chooseRecordingFolder() },
                        onClearRecordingFolder = { clearRecordingFolder() },
                        onPlayAudio = { entry -> playAudio(entry) },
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
        audioPermissionGranted = hasPermission(audioReadPermission())
        microphonePermissionGranted = hasPermission(Manifest.permission.RECORD_AUDIO)
        updateCallScreeningRoleState()
        refreshCallHistory()
        if (recordingFolderUri != null) refreshAudioLibraryOrFolder()
        else if (audioPermissionGranted) refreshAudioLibrary()
        if (permissionGranted) startCallStateMonitoring()
    }

    private fun enableAutomaticRecording() {
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    private fun audioReadPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_AUDIO"
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun refreshAudioLibrary() {
        if (!hasPermission(audioReadPermission())) {
            audioEntries = emptyList()
            audioLibraryStatus = "Нет разрешения на чтение аудиофайлов."
            return
        }
        audioLibraryStatus = "Идёт поиск аудиофайлов…"
        val found = mutableListOf<AudioEntry>()
        var totalAudioFiles = 0
        val projection = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED
        )
        if (Build.VERSION.SDK_INT >= 29) {
            projection.add(MediaStore.Audio.Media.RELATIVE_PATH)
        }
        try {
            contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection.toTypedArray(),
                null,
                null,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val pathCol = if (Build.VERSION.SDK_INT >= 29)
                    cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH) else -1
                while (cursor.moveToNext()) {
                    totalAudioFiles++
                    if (found.size >= 200) continue
                    val name = cursor.getString(nameCol) ?: "Аудиофайл"
                    val id = cursor.getLong(idCol)
                    val durationMs = cursor.getLong(durationCol)
                    val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
                        .format(Date(cursor.getLong(dateCol) * 1000L))
                    val duration = durationMs / 1000L
                    val length = "%d:%02d".format(duration / 60, duration % 60)
                    val uri = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.toString())
                    val path = if (pathCol >= 0) cursor.getString(pathCol).orEmpty() else ""
                    val details = listOf(date, length, path.trimEnd('/')).filter { it.isNotBlank() }.joinToString(" · ")
                    found.add(AudioEntry(id, name, details, uri))
                }
            } ?: run {
                audioEntries = emptyList()
                audioLibraryStatus = "Android не вернул список аудиофайлов. Проверьте разрешение и повторите поиск."
                return
            }
            audioEntries = found
            audioLibraryStatus = if (totalAudioFiles == 0) {
                "Android не обнаружил аудиофайлы в общей медиатеке. Файлы в закрытых папках приложений могут быть недоступны."
            } else {
                "Android обнаружил аудиофайлов: ${totalAudioFiles}. Показаны последние ${found.size}. Это все аудиофайлы, не только записи звонков."
            }
        } catch (e: Exception) {
            audioEntries = emptyList()
            audioLibraryStatus = "Ошибка поиска аудио: ${e.javaClass.simpleName}: ${e.message ?: "без подробностей"}"
        }
    }

    private fun clearRecordingFolder() {
        getSharedPreferences("recorder_one", MODE_PRIVATE).edit().remove("recordings_tree_uri").apply()
        recordingFolderUri?.let { uri ->
            try { contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
        }
        recordingFolderUri = null
        recordingFolderName = "Папка не выбрана"
        refreshAudioLibrary()
    }

    private fun refreshAudioLibraryOrFolder() {
        val folder = recordingFolderUri
        if (folder != null) loadRecordingFolder(folder)
        else refreshAudioLibrary()
    }

    private fun chooseRecordingFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        recordingFolderLauncher.launch(intent)
    }

    private fun loadRecordingFolder(treeUri: Uri) {
        audioLibraryStatus = "Поиск файлов в выбранной папке…"
        val found = mutableListOf<AudioEntry>()
        try {
            val root = DocumentFile.fromTreeUri(this, treeUri)
                ?: throw IllegalStateException("Папка недоступна")
            fun scan(folder: DocumentFile, depth: Int) {
                if (depth > 5 || found.size >= 300) return
                val children = folder.listFiles().sortedByDescending { it.lastModified() }
                children.forEach { file ->
                    if (found.size >= 300) return
                    if (file.isDirectory) {
                        scan(file, depth + 1)
                    } else {
                        val name = file.name ?: "Аудиофайл"
                        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                        val audio = file.type?.startsWith("audio/") == true ||
                            ext in setOf("m4a", "mp3", "aac", "amr", "wav", "ogg", "3gp", "opus", "flac", "3gpp", "mp4")
                        if (audio) {
                            val modifiedAt = file.lastModified()
                            val modified = if (modifiedAt > 0)
                                SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(modifiedAt))
                                else "Дата неизвестна"
                            val details = "$modified · ${file.parentFile?.name ?: "Выбранная папка"}"
                            found.add(AudioEntry(file.uri.toString().hashCode().toLong(), name, details, file.uri))
                        }
                    }
                }
            }
            scan(root, 0)
            audioEntries = found
            audioLibraryStatus = if (found.isEmpty())
                "В выбранной папке и её подпапках аудиофайлы не найдены. Попробуйте выбрать другую папку."
            else "В выбранной папке найдено аудиофайлов: ${found.size}."
        } catch (e: Exception) {
            audioEntries = emptyList()
            audioLibraryStatus = "Ошибка чтения папки: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun playAudio(entry: AudioEntry) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(entry.uri, "audio/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (_: Exception) { }
    }

    private fun chooseBackupFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        backupFolderLauncher.launch(intent)
    }

    private fun writeAutomaticBackup(treeUri: Uri) {
        val prefs = getSharedPreferences("recorder_one", MODE_PRIVATE)
        val history = JSONArray(prefs.getString("call_history", "[]") ?: "[]")
        val backup = JSONObject().apply {
            put("format", "recorder-one-call-history")
            put("version", 1)
            put("exportedAt", System.currentTimeMillis())
            put("callHistory", history)
        }
        val folder = DocumentFile.fromTreeUri(this, treeUri)
            ?: throw IllegalStateException("Папка недоступна")
        var file = folder.findFile("recorder-one-auto-backup.json")
        if (file == null) file = folder.createFile("application/json", "recorder-one-auto-backup.json")
        val target = file ?: throw IllegalStateException("Не удалось создать файл автокопии")
        contentResolver.openOutputStream(target.uri, "wt")?.use { output ->
            output.write(backup.toString(2).toByteArray(Charsets.UTF_8))
            output.flush()
        } ?: throw IllegalStateException("Не удалось записать автокопию")
        prefs.edit().putLong("auto_backup_last_saved", System.currentTimeMillis()).apply()
    }

    private fun exportCallHistoryBackup(uri: Uri) {
        try {
            val prefs = getSharedPreferences("recorder_one", MODE_PRIVATE)
            val history = JSONArray(prefs.getString("call_history", "[]") ?: "[]")
            val backup = JSONObject().apply {
                put("format", "recorder-one-call-history")
                put("version", 1)
                put("exportedAt", System.currentTimeMillis())
                put("callHistory", history)
            }
            contentResolver.openOutputStream(uri)?.use { output ->
                output.write(backup.toString(2).toByteArray(Charsets.UTF_8))
                output.flush()
            } ?: throw IllegalStateException("Не удалось создать файл")
            backupStatus = "Резервная копия журнала сохранена. Записей: ${history.length()}."
        } catch (e: Exception) {
            backupStatus = "Ошибка сохранения копии: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun importCallHistoryBackup(uri: Uri) {
        try {
            val json = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: throw IllegalStateException("Не удалось прочитать файл")
            val backup = JSONObject(json)
            if (backup.optString("format") != "recorder-one-call-history" || backup.optInt("version") != 1) {
                throw IllegalArgumentException("Формат резервной копии не поддерживается")
            }
            val history = backup.optJSONArray("callHistory")
                ?: throw IllegalArgumentException("В файле нет журнала звонков")
            val saved = getSharedPreferences("recorder_one", MODE_PRIVATE).edit()
                .putString("call_history", history.toString())
                .commit()
            if (!saved) throw IllegalStateException("Не удалось записать журнал в память приложения")
            refreshCallHistory()
            backupFolderUri?.let { writeAutomaticBackup(it) }
            backupStatus = "Журнал восстановлен. Записей: ${history.length()}."
        } catch (e: Exception) {
            backupStatus = "Ошибка восстановления: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun refreshCallHistory() {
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
                result.add(CallEntry(title, displayType + " · " + time + " · " + durationText))
            }
        } catch (_: Exception) { }
        callHistory = result
        val prefs = getSharedPreferences("recorder_one", MODE_PRIVATE)
        val autoStatus = prefs.getString("auto_backup_status", null)
        if (!autoStatus.isNullOrBlank()) {
            backupStatus = autoStatus
        } else if (prefs.getString("backup_tree_uri", null) != null) {
            backupStatus = "Автокопирование настроено. Копия обновляется после изменений журнала."
        }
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
    audioPermissionGranted: Boolean,
    microphonePermissionGranted: Boolean,
    onEnableAutomaticRecording: () -> Unit,
    audioEntries: List<AudioEntry>,
    audioLibraryStatus: String,
    recordingFolderName: String,
    backupStatus: String,
    backupFolderName: String,
    onChooseBackupFolder: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onEnableCallScreeningRole: () -> Unit,
    onRequestPhonePermission: () -> Unit,
    onRequestContactsPermission: () -> Unit,
    onRequestAudioPermission: () -> Unit,
    onRefreshAudioLibrary: () -> Unit,
    onChooseRecordingFolder: () -> Unit,
    onClearRecordingFolder: () -> Unit,
    onPlayAudio: (AudioEntry) -> Unit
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
                        Text("Это нужно, чтобы вместо номера показывать имя абонента из ваших контактов.")
                    } else {
                        Text("Доступ к контактам предоставлен.")
                    }
                }
            }
        }
        item {
            Card {
                Column(Modifier.padding(16.dp)) {
                    Text("Автоматическая запись звонков — эксперимент", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("RECORDER ONE будет включать запись микрофона при активном телефонном разговоре и сохранять файл в Music/Recorder One. Это не прямой доступ к звуку телефонной линии: голос собеседника может быть тихим или не попасть в файл, особенно при использовании гарнитуры.")
                    Text(if (microphonePermissionGranted) "Разрешение на микрофон предоставлено." else "Нужно разрешить доступ к микрофону.")
                    Button(onClick = onEnableAutomaticRecording) { Text(if (microphonePermissionGranted) "Включить службу записи" else "Разрешить микрофон и настроить запись") }
                    Text("После открытия настроек Android включи службу «RECORDER ONE — автоматическая запись». Содержимое экрана служба не читает.")
                }
            }
        }
        item {
            Card {
                Column(Modifier.padding(16.dp)) {
                    Text("Резервная копия журнала", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("Выберите отдельную папку для автоматической копии. После каждого изменения журнала RECORDER ONE будет обновлять в ней один JSON-файл.")
                    Text("Папка автокопии: $backupFolderName")
                    Button(onClick = onChooseBackupFolder) { Text("Выбрать папку для автокопии") }
                    Text("Ручное сохранение и восстановление:")
                    Button(onClick = onExportBackup) { Text("Сохранить копию журнала") }
                    Button(onClick = onImportBackup) { Text("Восстановить журнал из файла") }
                    Text(backupStatus)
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
            Card {
                Column(Modifier.padding(16.dp)) {
                    Text("Библиотека записей", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("Просмотр готовых аудиофайлов из общей медиатеки или выбранной папки. Новые и недавно изменённые файлы показываются первыми. Это доступ к уже созданным файлам, а не запись телефонного разговора.")
                    Text("Выбранная папка: $recordingFolderName")
                    Button(onClick = onChooseRecordingFolder) {
                        Text("Выбрать папку с записями")
                    }
                    if (recordingFolderName != "Папка не выбрана") {
                        Button(onClick = onClearRecordingFolder) {
                            Text("Сбросить папку и показать все аудио")
                        }
                    }
                    if (!audioPermissionGranted && recordingFolderName == "Папка не выбрана") {
                        Button(onClick = onRequestAudioPermission) {
                            Text("Разрешить доступ к общей медиатеке")
                        }
                    }
                    Button(onClick = onRefreshAudioLibrary) {
                        Text("Обновить выбранную папку")
                    }
                    Text(audioLibraryStatus)
                }
            }
        }
        if (audioEntries.isNotEmpty()) {
            items(audioEntries, key = { "audio_${it.id}" }) { entry ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, style = MaterialTheme.typography.titleSmall)
                            Text(entry.details, style = MaterialTheme.typography.bodySmall)
                        }
                        Button(onClick = { onPlayAudio(entry) }) { Text("Слушать") }
                    }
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
                CallHistoryCard(entry = entry)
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
private fun CallHistoryCard(entry: CallEntry) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            Text(entry.details, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
