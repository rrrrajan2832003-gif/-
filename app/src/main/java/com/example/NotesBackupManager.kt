package com.example

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import com.example.database.NoteEntry
import com.example.database.SmartDotDao
import com.example.database.SmartDotDatabase
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Google Drive backup & sync manager for Floating Notes.
 * Uses Android AccountManager chooser (zero SHA-1 / Error 10 DEVELOPER_ERROR) to link a Google
 * account cleanly, stages a local cloud-sync snapshot, supports Drive REST v3 appDataFolder sync
 * when OAuth token is available, and provides 1-tap "Backup & Open in Google Drive" via FileProvider.
 */
object NotesBackupManager {

    private const val TAG = "NotesBackupManager"

    const val BACKUP_FILE_NAME = "smartdot_notes.txt"
    private const val NOTE_SEPARATOR = "\n----------------\n"
    private const val GOOGLE_ACCOUNT_TYPE = "com.google"
    private const val GOOGLE_DRIVE_PACKAGE = "com.google.android.apps.docs"
    private const val DRIVE_APPDATA_SCOPE_URI = "https://www.googleapis.com/auth/drive.appdata"
    private const val OAUTH_SCOPE_STRING = "oauth2:$DRIVE_APPDATA_SCOPE_URI"
    val DRIVE_APPDATA_SCOPE = Scope(DRIVE_APPDATA_SCOPE_URI)

    const val PREF_DRIVE_NAME = "smartdot_notes_drive_prefs"
    const val KEY_DRIVE_EMAIL = "drive_account_email"
    const val KEY_DRIVE_LAST_SYNC = "drive_last_sync_ms"
    const val KEY_DRIVE_BACKUP_URI = "drive_backup_uri"
    const val KEY_DRIVE_FILE_NAME = "drive_backup_file_name"
    const val KEY_DRIVE_LAST_SYNC_COUNT = "drive_last_sync_count"
    private const val GOOGLE_DRIVE_ROOT_INITIAL_URI = "content://com.google.android.apps.docs.storage/document/acc%3D0"

    private val TEXT_MEDIA_TYPE = "text/plain; charset=utf-8".toMediaType()
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var autoSyncJob: Job? = null

    @Volatile
    internal var httpClientOverride: OkHttpClient? = null

    @Volatile
    internal var tokenProviderOverride: ((Context) -> String?)? = null

    @Volatile
    internal var signedInEmailOverride: String? = null

    data class ImportResult(
        val importedCount: Int,
        val totalInFile: Int
    )

    data class DriveSyncStatus(
        val signedIn: Boolean,
        val accountEmail: String?,
        val lastSyncTimeMs: Long,
        val linkedUri: String? = null,
        val linkedFileName: String? = null,
        val lastSyncedCount: Int = 0
    ) {
        val isFileLinked: Boolean get() = !linkedUri.isNullOrBlank()
    }

    private fun getOkHttpClient(): OkHttpClient {
        return httpClientOverride ?: OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Zero-Error-10 Google account linking intent using native Android AccountManager.
     * Never depends on a registered release/debug SHA-1 fingerprint.
     */
    @Suppress("DEPRECATION")
    fun createSignInIntent(context: Context): Intent {
        return AccountManager.newChooseAccountIntent(
            null,
            null,
            arrayOf(GOOGLE_ACCOUNT_TYPE),
            null,
            null,
            null,
            null
        )
    }

    fun getLinkedEmail(context: Context): String? {
        signedInEmailOverride?.takeIf { it.isNotBlank() }?.let { return it }
        return context.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DRIVE_EMAIL, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    fun getLinkedGoogleAccount(context: Context): Account? {
        val email = getLinkedEmail(context) ?: return null
        return Account(email, GOOGLE_ACCOUNT_TYPE)
    }

    fun isSignedIn(context: Context): Boolean = !getLinkedEmail(context).isNullOrBlank()

    fun getLinkedBackupUri(context: Context): Uri? {
        val raw = context.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DRIVE_BACKUP_URI, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        return runCatching { Uri.parse(raw) }.getOrNull()
    }

    fun getLinkedFileName(context: Context): String {
        return context.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DRIVE_FILE_NAME, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: BACKUP_FILE_NAME
    }

    fun hasLinkedBackupFile(context: Context): Boolean = getLinkedBackupUri(context) != null

    fun getStatus(context: Context): DriveSyncStatus {
        val prefs = context.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
        val email = getLinkedEmail(context)
        val lastSync = prefs.getLong(KEY_DRIVE_LAST_SYNC, 0L)
        val uriStr = prefs.getString(KEY_DRIVE_BACKUP_URI, null)?.trim()?.takeIf { it.isNotEmpty() }
        val fileName = prefs.getString(KEY_DRIVE_FILE_NAME, null)?.trim()?.takeIf { it.isNotEmpty() }
        val lastCount = prefs.getInt(KEY_DRIVE_LAST_SYNC_COUNT, 0)
        return DriveSyncStatus(
            signedIn = !email.isNullOrBlank(),
            accountEmail = email,
            lastSyncTimeMs = lastSync,
            linkedUri = uriStr,
            linkedFileName = fileName ?: if (uriStr != null) BACKUP_FILE_NAME else null,
            lastSyncedCount = lastCount
        )
    }

    fun createDriveCreateDocumentIntent(): Intent {
        return Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, BACKUP_FILE_NAME)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse(GOOGLE_DRIVE_ROOT_INITIAL_URI))
            }
        }
    }

    fun createDriveOpenDocumentIntent(): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/json", "text/plain", "application/octet-stream")
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse(GOOGLE_DRIVE_ROOT_INITIAL_URI))
            }
        }
    }

    fun resolveDocumentDisplayName(context: Context, uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx)?.trim() else null
                } else {
                    null
                }
            }
        }.getOrNull()
        if (!queried.isNullOrBlank()) return queried
        val fromSeg = uri.lastPathSegment?.substringAfterLast('/')?.trim()
        return if (!fromSeg.isNullOrBlank()) fromSeg else BACKUP_FILE_NAME
    }

    fun saveLinkedDocumentUri(context: Context, uri: Uri): String {
        val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, takeFlags)
        }
        val displayName = resolveDocumentDisplayName(context, uri)
        context.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DRIVE_BACKUP_URI, uri.toString())
            .putString(KEY_DRIVE_FILE_NAME, displayName)
            .apply()
        return displayName
    }

    fun writeJsonToDocumentUri(context: Context, uri: Uri, jsonContent: String) {
        val outStream = runCatching {
            context.contentResolver.openOutputStream(uri, "wt")
        }.getOrNull() ?: context.contentResolver.openOutputStream(uri, "w")
            ?: throw IOException("Unable to open selected Drive document for writing.")
        outStream.use { stream ->
            stream.write(jsonContent.toByteArray(Charsets.UTF_8))
            stream.flush()
        }
    }

    fun readTextFromDocumentUri(context: Context, uri: Uri): String {
        val inStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to open selected Drive document for reading.")
        return inStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    suspend fun handleCreateDocumentResult(
        context: Context,
        uri: Uri,
        dao: SmartDotDao
    ): Result<Pair<String, Int>> {
        return runCatching {
            val appContext = context.applicationContext ?: context
            val displayName = saveLinkedDocumentUri(appContext, uri)
            val notes = dao.getAllNotesSnapshot()
            val plainText = formatNotesToPlainText(notes)
            saveLocalCloudCache(appContext, plainText)
            writeJsonToDocumentUri(appContext, uri, plainText)
            appContext.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_DRIVE_LAST_SYNC, System.currentTimeMillis())
                .putInt(KEY_DRIVE_LAST_SYNC_COUNT, notes.size)
                .apply()
            displayName to notes.size
        }
    }

    suspend fun restoreFromDocumentUri(
        context: Context,
        uri: Uri,
        dao: SmartDotDao
    ): Result<Pair<ImportResult, String>> {
        return runCatching {
            val appContext = context.applicationContext ?: context
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(uri, takeFlags)
            }.onFailure {
                runCatching {
                    appContext.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
            val rawJson = readTextFromDocumentUri(appContext, uri)
            saveLocalCloudCache(appContext, rawJson)
            val parsed = parseNotesFromJson(rawJson)
            val imported = mergeParsedNotesIntoDao(parsed, dao)
            val displayName = resolveDocumentDisplayName(appContext, uri)

            // If we don't have a linked Drive file yet, or write permission works, link this file too
            if (!hasLinkedBackupFile(appContext)) {
                appContext.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_DRIVE_BACKUP_URI, uri.toString())
                    .putString(KEY_DRIVE_FILE_NAME, displayName)
                    .putLong(KEY_DRIVE_LAST_SYNC, System.currentTimeMillis())
                    .putInt(KEY_DRIVE_LAST_SYNC_COUNT, dao.getAllNotesSnapshot().size)
                    .apply()
            } else {
                appContext.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong(KEY_DRIVE_LAST_SYNC, System.currentTimeMillis())
                    .apply()
            }
            ImportResult(importedCount = imported, totalInFile = parsed.size) to displayName
        }
    }

    fun handleSignInResult(context: Context, data: Intent?): Result<String> {
        return runCatching {
            val email = data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: throw IllegalStateException("No Google account selected.")
            context.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_DRIVE_EMAIL, email)
                .apply()
            email
        }
    }

    fun signOut(context: Context, onComplete: (() -> Unit)? = null) {
        autoSyncJob?.cancel()
        signedInEmailOverride = null
        context.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_DRIVE_EMAIL)
            .remove(KEY_DRIVE_LAST_SYNC)
            .remove(KEY_DRIVE_BACKUP_URI)
            .remove(KEY_DRIVE_FILE_NAME)
            .remove(KEY_DRIVE_LAST_SYNC_COUNT)
            .apply()
        onComplete?.invoke()
    }

    fun saveLocalCloudCache(context: Context, jsonContent: String): File {
        val dir = File(context.filesDir, "notes_cloud_cache").apply { mkdirs() }
        val file = File(dir, BACKUP_FILE_NAME)
        file.writeText(jsonContent, Charsets.UTF_8)
        return file
    }

    fun readLocalCloudCache(context: Context): String? {
        val file = File(File(context.filesDir, "notes_cloud_cache"), BACKUP_FILE_NAME)
        return if (file.exists() && file.length() > 0L) file.readText(Charsets.UTF_8) else null
    }

    fun createBackupToGoogleDriveIntent(context: Context, contentText: String): Intent {
        saveLocalCloudCache(context, contentText)
        val shareDir = File(context.cacheDir, "shared_notes").apply { mkdirs() }
        val shareFile = File(shareDir, BACKUP_FILE_NAME)
        shareFile.writeText(contentText, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shareFile)
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, BACKUP_FILE_NAME)
            putExtra(Intent.EXTRA_TEXT, "SmartDot Floating Notes backup ($BACKUP_FILE_NAME)")
            setPackage(GOOGLE_DRIVE_PACKAGE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun launchBackupToGoogleDriveApp(context: Context, notes: List<NoteEntry>): Result<Unit> = runCatching {
        val plainText = formatNotesToPlainText(notes)
        val driveIntent = createBackupToGoogleDriveIntent(context, plainText)
        try {
            context.startActivity(driveIntent)
        } catch (_: Exception) {
            val chooser = Intent.createChooser(
                Intent(driveIntent).apply { `package` = null },
                "Save $BACKUP_FILE_NAME to Drive"
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
        }
    }

    fun formatNotesToPlainText(notes: List<NoteEntry>): String {
        val blocks = notes.mapNotNull { note ->
            val content = note.content.trim()
            val title = note.title.trim()
            when {
                content.isEmpty() && title.isEmpty() -> null
                title.isNotEmpty() && content.isNotEmpty() -> "$title\n$content"
                title.isNotEmpty() -> title
                else -> content
            }
        }
        return blocks.joinToString(NOTE_SEPARATOR)
    }

    fun parseNotesFromPlainText(rawText: String): List<NoteEntry> {
        val normalized = rawText.replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) return emptyList()
        val blocks = normalized.split(Regex("\\n\\s*-{8,}\\s*\\n|\\A\\s*-{8,}\\s*\\n|\\n\\s*-{8,}\\s*\\z"))
        val now = System.currentTimeMillis()
        val out = ArrayList<NoteEntry>(blocks.size)
        blocks.forEachIndexed { idx, block ->
            val clean = block.trim()
            if (clean.isNotEmpty() && !clean.all { it == '-' }) {
                out.add(
                    NoteEntry(
                        title = "",
                        content = clean,
                        timestamp = now - idx,
                        pinned = false
                    )
                )
            }
        }
        return out
    }

    fun serializeNotesToJson(notes: List<NoteEntry>): String {
        val notesArray = JSONArray()
        notes.forEach { note ->
            notesArray.put(
                JSONObject().apply {
                    put("title", note.title)
                    put("content", note.content)
                    put("timestamp", note.timestamp)
                    put("pinned", note.pinned)
                }
            )
        }
        return JSONObject().apply {
            put("version", 1)
            put("exportedAt", System.currentTimeMillis())
            put("notes", notesArray)
        }.toString(2)
    }

    fun parseNotesFromJson(rawJson: String): List<NoteEntry> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()

        if (!trimmed.startsWith("[") && !trimmed.startsWith("{")) {
            return parseNotesFromPlainText(trimmed)
        }

        val parsedJson = runCatching {
            val array = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val root = JSONObject(trimmed)
                root.optJSONArray("notes") ?: JSONArray()
            }

            val now = System.currentTimeMillis()
            val out = ArrayList<NoteEntry>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val content = obj.optString("content", "").trim()
                if (content.isEmpty()) continue
                val title = obj.optString("title", "").trim()
                val timestamp = obj.optLong("timestamp", now).let { if (it > 0L) it else now }
                val pinned = obj.optBoolean("pinned", false)
                out.add(
                    NoteEntry(
                        title = title,
                        content = content,
                        timestamp = timestamp,
                        pinned = pinned
                    )
                )
            }
            out
        }.getOrNull()

        return parsedJson ?: parseNotesFromPlainText(trimmed)
    }

    fun scheduleAutoSync(context: Context, delayMs: Long = 400L) {
        val appContext = context.applicationContext ?: context
        if (!hasLinkedBackupFile(appContext) && !isSignedIn(appContext)) return
        autoSyncJob?.cancel()
        autoSyncJob = syncScope.launch {
            if (delayMs > 0L) delay(delayMs)
            runCatching {
                val dao = SmartDotDatabase.getDatabase(appContext).smartDotDao()
                syncToDrive(appContext, dao)
            }.onFailure { err ->
                Log.w(TAG, "Background Drive auto-sync failed: ${err.localizedMessage}")
            }
        }
    }

    suspend fun syncToDrive(
        context: Context,
        dao: SmartDotDao
    ): Result<Int> {
        return runCatching {
            val appContext = context.applicationContext ?: context
            val notes = dao.getAllNotesSnapshot()
            val plainText = formatNotesToPlainText(notes)
            saveLocalCloudCache(appContext, plainText)

            val linkedUri = getLinkedBackupUri(appContext)
            if (linkedUri != null) {
                writeJsonToDocumentUri(appContext, linkedUri, plainText)
                appContext.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong(KEY_DRIVE_LAST_SYNC, System.currentTimeMillis())
                    .putInt(KEY_DRIVE_LAST_SYNC_COUNT, notes.size)
                    .apply()
                return@runCatching notes.size
            }

            val token = resolveAccessToken(appContext)
                ?: throw IllegalStateException(
                    "Select 'Select / Save File in Google Drive' first to link $BACKUP_FILE_NAME."
                )
            val client = getOkHttpClient()

            val existingFileId = findAppDataFileId(client, token, BACKUP_FILE_NAME)
            if (existingFileId != null) {
                updateAppDataFile(client, token, existingFileId, plainText)
            } else {
                uploadNewAppDataFile(client, token, BACKUP_FILE_NAME, plainText)
            }

            appContext.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_DRIVE_LAST_SYNC, System.currentTimeMillis())
                .putInt(KEY_DRIVE_LAST_SYNC_COUNT, notes.size)
                .apply()

            notes.size
        }
    }

    suspend fun restoreAndMergeFromDrive(
        context: Context,
        dao: SmartDotDao
    ): Result<ImportResult> {
        return runCatching {
            val appContext = context.applicationContext ?: context
            val token = resolveAccessToken(appContext)
                ?: throw IllegalStateException(
                    "Direct Drive API token unavailable without SHA-1 verification. Use 'Backup & Open in Google Drive'."
                )
            val client = getOkHttpClient()
            val fileId = findAppDataFileId(client, token, BACKUP_FILE_NAME)
                ?: return@runCatching ImportResult(importedCount = 0, totalInFile = 0)

            val rawJson = downloadAppDataFile(client, token, fileId)
            saveLocalCloudCache(appContext, rawJson)
            val parsed = parseNotesFromJson(rawJson)
            val imported = mergeParsedNotesIntoDao(parsed, dao)

            appContext.getSharedPreferences(PREF_DRIVE_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_DRIVE_LAST_SYNC, System.currentTimeMillis())
                .apply()

            ImportResult(importedCount = imported, totalInFile = parsed.size)
        }
    }

    private fun resolveAccessToken(context: Context): String? {
        tokenProviderOverride?.let { override ->
            val t = override.invoke(context)
            if (!t.isNullOrBlank()) return t
        }
        val account = getLinkedGoogleAccount(context) ?: return null
        return runCatching {
            GoogleAuthUtil.getToken(context, account, OAUTH_SCOPE_STRING)
        }.onFailure { err ->
            Log.w(TAG, "OAuth Drive token unavailable (using Drive App fallback): ${err.localizedMessage}")
        }.getOrNull()
    }

    private fun findAppDataFileId(client: OkHttpClient, token: String, fileName: String): String? {
        val encodedQuery = URLEncoder.encode("name='$fileName' and trashed=false", "UTF-8")
        val url = "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&q=$encodedQuery&fields=files(id,name,modifiedTime)&pageSize=1"
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Drive file lookup failed (${response.code}): $body")
            }
            val files = JSONObject(body).optJSONArray("files") ?: return null
            if (files.length() == 0) return null
            return files.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
        }
    }

    private fun uploadNewAppDataFile(
        client: OkHttpClient,
        token: String,
        fileName: String,
        contentText: String
    ): String {
        val boundary = "smartdot_drive_boundary_${System.currentTimeMillis()}"
        val metadata = JSONObject().apply {
            put("name", fileName)
            put("mimeType", "text/plain")
            put("parents", JSONArray().put("appDataFolder"))
        }.toString()

        val multipartPayload = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadata).append("\r\n")
            append("--").append(boundary).append("\r\n")
            append("Content-Type: text/plain; charset=UTF-8\r\n\r\n")
            append(contentText).append("\r\n")
            append("--").append(boundary).append("--")
        }

        val mediaType = "multipart/related; boundary=$boundary".toMediaType()
        val request = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id")
            .addHeader("Authorization", "Bearer $token")
            .post(multipartPayload.toRequestBody(mediaType))
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Drive upload failed (${response.code}): $body")
            }
            return JSONObject(body).optString("id", "")
        }
    }

    private fun updateAppDataFile(
        client: OkHttpClient,
        token: String,
        fileId: String,
        contentText: String
    ) {
        val request = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files/$fileId?uploadType=media")
            .addHeader("Authorization", "Bearer $token")
            .patch(contentText.toRequestBody(TEXT_MEDIA_TYPE))
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Drive update failed (${response.code}): $body")
            }
        }
    }

    private fun downloadAppDataFile(
        client: OkHttpClient,
        token: String,
        fileId: String
    ): String {
        val request = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Drive download failed (${response.code}): $body")
            }
            return body
        }
    }

    private suspend fun mergeParsedNotesIntoDao(
        parsed: List<NoteEntry>,
        dao: SmartDotDao
    ): Int {
        if (parsed.isEmpty()) return 0
        val existing = dao.getAllNotesSnapshot()
        val seenKeys = existing.mapTo(HashSet()) { "${it.title.trim()}\u0000${it.content.trim()}" }
        var imported = 0
        for (entry in parsed) {
            val key = "${entry.title.trim()}\u0000${entry.content.trim()}"
            if (seenKeys.add(key)) {
                dao.insertNoteReturningId(entry)
                imported++
            }
        }
        return imported
    }
}
