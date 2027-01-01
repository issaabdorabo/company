package com.example.data.cloud

import android.content.Context
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

data class CloudBackupItem(
    val id: String = "",
    val userEmail: String = "",
    val name: String = "",
    val orgName: String = "",
    val appVersion: String = BuildConfig.VERSION_NAME,
    val warehouseCount: Long = 0L,
    val itemCount: Long = 0L,
    val voucherCount: Long = 0L,
    val sizeBytes: Long = 0L,
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L,
    val backupJson: String = "",
    val backupSetId: String = "",
    val backupSetTimestamp: Long = 0L,
    val backupPartType: String = "",
    val backupPartTitle: String = "",
    val backupWarehouseId: Long? = null,
    val backupWarehouseName: String = "",
    val backupPartIndex: Int = 0,
    val backupPartCount: Int = 0
)

data class CloudMonthlyReportReference(
    val id: String,
    val name: String,
    val category: String,
    val categoryKey: String,
    val month: Int,
    val year: Int,
    val userEmail: String,
    val updatedAtMillis: Long = 0L,
    val revision: Long = 0L
)

class CloudBackupRepository(
    @Suppress("UNUSED_PARAMETER") context: Context? = null,
    private val httpClient: OkHttpClient = defaultDriveHttpClient()
) {
    suspend fun fetchCloudBackupsFromDrive(
        accessToken: String,
        accountEmail: String
    ): Result<List<CloudBackupItem>> = withContext(Dispatchers.IO) {
        try {
            val q = "'appDataFolder' in parents and trashed = false and appProperties has { key='$PROP_TYPE' and value='$PROP_TYPE_VALUE' }"
            val encodedQ = URLEncoder.encode(q, "UTF-8")
            val encodedFields = URLEncoder.encode(
                "nextPageToken,files(id,name,description,size,createdTime,modifiedTime,appProperties)",
                "UTF-8"
            )
            val items = mutableListOf<CloudBackupItem>()
            var pageToken: String? = null

            do {
                val pageTokenQuery = pageToken?.let {
                    "&pageToken=" + URLEncoder.encode(it, "UTF-8")
                }.orEmpty()
                val url = "$DRIVE_API_BASE/files?q=$encodedQ&spaces=appDataFolder&fields=$encodedFields&orderBy=modifiedTime%20desc&pageSize=100$pageTokenQuery"
                val request = Request.Builder()
                    .url(url)
                    .addHeader("Authorization", "Bearer $accessToken")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    val respBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val errorMessage = parseGoogleApiError(
                            statusCode = response.code,
                            body = respBody,
                            fallback = "تعذر جلب النسخ الاحتياطية من Google Drive"
                        )
                        android.util.Log.e(
                            "CloudBackupRepository",
                            "Drive files.list failed: $errorMessage"
                        )
                        return@withContext Result.failure(
                            GoogleApiHttpException(
                                statusCode = response.code,
                                message = errorMessage
                            )
                        )
                    }

                    val root = JSONObject(respBody)
                    val filesArray = root.optJSONArray("files") ?: JSONArray()
                    for (index in 0 until filesArray.length()) {
                        val fileJson = filesArray.optJSONObject(index) ?: continue
                        items += parseDriveFileToBackupItem(fileJson, accountEmail)
                    }
                    pageToken = root.optString("nextPageToken")
                        .takeIf { it.isNotBlank() && it != "null" }
                }
            } while (pageToken != null)

            Result.success(items.sortedByDescending { maxOf(it.updatedAtMillis, it.createdAtMillis) })
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    /**
     * Keep only the newest backups in this app's private Google Drive appDataFolder.
     * A failed delete is reported to the caller; it is never silently ignored.
     */
    suspend fun retainLatestCloudBackups(
        accessToken: String,
        accountEmail: String,
        keepCount: Int = 5
    ): Result<Int> = withContext(Dispatchers.IO) {
        require(keepCount >= 1) { "يجب الاحتفاظ بنسخة واحدة على الأقل" }
        val listed = fetchCloudBackupsFromDrive(accessToken, accountEmail)
        if (listed.isFailure) return@withContext Result.failure(listed.exceptionOrNull()!!)
        // Retain complete backup sessions, never orphan a warehouse part by
        // counting individual files against the retention limit.
        val groups = listed.getOrThrow().groupBy { backup ->
            backup.backupSetId.takeIf { it.isNotBlank() } ?: ("legacy:" + backup.id)
        }
        val overflow = groups.entries
            .sortedByDescending { entry ->
                entry.value.maxOfOrNull {
                    maxOf(it.backupSetTimestamp, it.createdAtMillis, it.updatedAtMillis)
                } ?: 0L
            }
            .drop(keepCount)
            .flatMap { it.value }
        var deleted = 0
        for (backup in overflow) {
            val result = deleteCloudBackup(accessToken, backup.id)
            if (result.isFailure) return@withContext Result.failure(result.exceptionOrNull()!!)
            deleted++
        }
        Result.success(deleted)
    }

    suspend fun createCloudBackup(
        accessToken: String,
        userEmail: String,
        name: String,
        orgName: String,
        warehouseCount: Int,
        itemCount: Int,
        voucherCount: Int,
        backupJson: String,
        backupSetId: String = "",
        backupSetTimestamp: Long = 0L,
        backupPartType: String = "",
        backupPartTitle: String = "",
        backupWarehouseId: Long? = null,
        backupWarehouseName: String = "",
        backupPartIndex: Int = 0,
        backupPartCount: Int = 0
    ): Result<CloudBackupItem> = withContext(Dispatchers.IO) {
        try {
            val cleanName = name.trim().ifBlank { "نسخة_سحابية" }.take(120)
            val cleanEmail = userEmail.trim().take(160)
            val cleanOrg = orgName.trim().take(160)
            val jsonBytes = backupJson.toByteArray(Charsets.UTF_8)

            val folderId = ensureBackupFolderId(accessToken).getOrNull()

            val safeFileTitle = cleanName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val metadataJson = JSONObject().apply {
                put("name", "$safeFileTitle.json")
                put("mimeType", "application/json")
                put("description", cleanName)
                if (!folderId.isNullOrBlank()) {
                    put("parents", JSONArray().put(folderId))
                }
                put(
                    "appProperties",
                    JSONObject().apply {
                        put(PROP_TYPE, PROP_TYPE_VALUE)
                        put(PROP_BACKUP_NAME, cleanName)
                        put(PROP_USER_EMAIL, cleanEmail)
                        put(PROP_ORG_NAME, cleanOrg)
                        put(PROP_APP_VERSION, BuildConfig.VERSION_NAME.take(32))
                        put(PROP_WAREHOUSE_COUNT, warehouseCount.coerceAtLeast(0).toString())
                        put(PROP_ITEM_COUNT, itemCount.coerceAtLeast(0).toString())
                        put(PROP_VOUCHER_COUNT, voucherCount.coerceAtLeast(0).toString())
                        if (backupSetId.isNotBlank()) put(PROP_BACKUP_SET_ID, backupSetId.take(120))
                        if (backupSetTimestamp > 0L) put(PROP_BACKUP_SET_TIMESTAMP, backupSetTimestamp.toString())
                        if (backupPartType.isNotBlank()) put(PROP_BACKUP_PART_TYPE, backupPartType.take(32))
                        if (backupPartTitle.isNotBlank()) put(PROP_BACKUP_PART_TITLE, backupPartTitle.take(120))
                        if (backupWarehouseId != null && backupWarehouseId > 0L) put(PROP_BACKUP_WAREHOUSE_ID, backupWarehouseId.toString())
                        if (backupWarehouseName.isNotBlank()) put(PROP_BACKUP_WAREHOUSE_NAME, backupWarehouseName.take(100))
                        if (backupPartIndex > 0) put(PROP_BACKUP_PART_INDEX, backupPartIndex.toString())
                        if (backupPartCount > 0) put(PROP_BACKUP_PART_COUNT, backupPartCount.toString())
                    }
                )
            }.toString()

            val boundary = "smart_inv_boundary_${UUID.randomUUID().toString().replace("-", "")}"
            val multipartBody = buildString {
                append("--$boundary\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                append(metadataJson)
                append("\r\n--$boundary\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                append(backupJson)
                append("\r\n--$boundary--")
            }

            val encodedFields = URLEncoder.encode(
                "id,name,description,size,createdTime,modifiedTime,appProperties",
                "UTF-8"
            )
            val request = Request.Builder()
                .url("$DRIVE_UPLOAD_BASE/files?uploadType=multipart&fields=$encodedFields")
                .addHeader("Authorization", "Bearer $accessToken")
                .post(
                    multipartBody.toByteArray(Charsets.UTF_8)
                        .toRequestBody("multipart/related; boundary=$boundary".toMediaType())
                )
                .build()

            httpClient.newCall(request).execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        GoogleApiHttpException(
                            statusCode = response.code,
                            message = parseGoogleApiError(
                                statusCode = response.code,
                                body = respBody,
                                fallback = "تعذر رفع النسخة الاحتياطية إلى Google Drive"
                            )
                        )
                    )
                }
                val fileJson = JSONObject(respBody)
                val created = parseDriveFileToBackupItem(fileJson, cleanEmail).copy(
                    sizeBytes = jsonBytes.size.toLong().coerceAtLeast(1L),
                    backupJson = backupJson
                )
                Result.success(created)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadBackupJson(
        accessToken: String,
        fileId: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            require(fileId.isNotBlank()) { "معرف النسخة في Google Drive غير صالح." }
            val request = Request.Builder()
                .url("$DRIVE_API_BASE/files/$fileId?alt=media")
                .addHeader("Authorization", "Bearer $accessToken")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        GoogleApiHttpException(
                            statusCode = response.code,
                            message = parseGoogleApiError(
                                statusCode = response.code,
                                body = respBody,
                                fallback = "تعذر تنزيل محتوى النسخة من Google Drive"
                            )
                        )
                    )
                }
                if (respBody.isBlank()) {
                    return@withContext Result.failure(
                        IllegalStateException("ملف النسخة المختار في Google Drive فارغ.")
                    )
                }
                Result.success(respBody)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun renameCloudBackup(
        accessToken: String,
        fileId: String,
        newName: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            require(fileId.isNotBlank()) { "معرف النسخة غير صالح." }
            val cleanName = newName.trim().take(120)
            require(cleanName.isNotEmpty()) { "يرجى إدخال اسم صالح للنسخة الاحتياطية." }

            val safeFileTitle = cleanName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val patchJson = JSONObject().apply {
                put("name", "$safeFileTitle.json")
                put("description", cleanName)
                put("appProperties", JSONObject().put(PROP_BACKUP_NAME, cleanName))
            }.toString()

            val request = Request.Builder()
                .url("$DRIVE_API_BASE/files/$fileId")
                .addHeader("Authorization", "Bearer $accessToken")
                .patch(patchJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        GoogleApiHttpException(
                            statusCode = response.code,
                            message = parseGoogleApiError(
                                statusCode = response.code,
                                body = respBody,
                                fallback = "تعذر تعديل اسم النسخة في Google Drive"
                            )
                        )
                    )
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun listMonthlyReportReferences(
        accessToken: String,
        accountEmail: String
    ): Result<List<CloudMonthlyReportReference>> = withContext(Dispatchers.IO) {
        try {
            val query = "'appDataFolder' in parents and trashed = false and appProperties has { key='reportType' and value='monthly_inventory_report' }"
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val fields = URLEncoder.encode("nextPageToken,files(id,name,description,modifiedTime,appProperties)", "UTF-8")
            val results = mutableListOf<CloudMonthlyReportReference>()
            var pageToken: String? = null
            do {
                val page = pageToken?.let { "&pageToken=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
                val request = Request.Builder()
                    .url("$DRIVE_API_BASE/files?q=$encodedQuery&spaces=appDataFolder&fields=$fields&orderBy=modifiedTime%20desc&pageSize=100$page")
                    .addHeader("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            GoogleApiHttpException(response.code, parseGoogleApiError(response.code, body, "تعذر جلب تقارير الجرد الشهرية من Google Drive"))
                        )
                    }
                    val root = JSONObject(body)
                    val files = root.optJSONArray("files") ?: JSONArray()
                    for (index in 0 until files.length()) {
                        val file = files.optJSONObject(index) ?: continue
                        val props = file.optJSONObject("appProperties") ?: continue
                        results += CloudMonthlyReportReference(
                            id = file.optString("id"),
                            name = props.optString("reportName").ifBlank { file.optString("name").removeSuffix(".json") },
                            category = props.optString("reportCategory"),
                            categoryKey = props.optString("reportCategoryKey"),
                            month = props.optString("reportMonth").toIntOrNull() ?: 0,
                            year = props.optString("reportYear").toIntOrNull() ?: 0,
                            userEmail = props.optString("userEmail").ifBlank { accountEmail },
                            updatedAtMillis = parseIsoTimestampMillis(file.optString("modifiedTime")),
                            revision = props.optString("reportRevision").toLongOrNull() ?: 0L
                        )
                    }
                    pageToken = root.optString("nextPageToken").takeIf { it.isNotBlank() && it != "null" }
                }
            } while (pageToken != null)
            Result.success(results.distinctBy { it.id }.sortedByDescending { it.updatedAtMillis })
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun upsertMonthlyReportReference(
        accessToken: String,
        accountEmail: String,
        reportName: String,
        category: String,
        categoryKey: String,
        month: Int,
        year: Int,
        reportJson: String,
        revision: Long
    ): Result<CloudMonthlyReportReference> = withContext(Dispatchers.IO) {
        try {
            require(month in 1..12 && year in 2000..2200) { "الشهر أو السنة غير صالحين" }
            val existing = listMonthlyReportReferences(accessToken, accountEmail).getOrThrow()
            val cleanName = reportName.trim().take(120)
            val safeFileName = cleanName.replace(Regex("[\\\\/:*?\\\"<>|]"), "_")
            val metadata = JSONObject().apply {
                put("name", "$safeFileName.json")
                put("mimeType", "application/json")
                put("description", cleanName)
                put("parents", JSONArray().put("appDataFolder"))
                put("appProperties", JSONObject().apply {
                    put("reportType", "monthly_inventory_report")
                    put("reportName", cleanName)
                    put("reportCategory", category.take(120))
                    put("reportCategoryKey", categoryKey.take(120))
                    put("reportMonth", month.toString())
                    put("reportYear", year.toString())
                    put("userEmail", accountEmail.trim().take(160))
                    put("reportVersion", "1")
                    put("reportRevision", revision.coerceAtLeast(0L).toString())
                })
            }.toString()
            val boundary = "smart_monthly_report_" + UUID.randomUUID().toString().replace("-", "")
            val multipart = buildString {
                append("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
                append(metadata)
                append("\r\n--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
                append(reportJson)
                append("\r\n--$boundary--")
            }
            val fields = URLEncoder.encode("id,name,description,modifiedTime,appProperties", "UTF-8")
            val request = Request.Builder()
                .url("$DRIVE_UPLOAD_BASE/files?uploadType=multipart&fields=$fields")
                .addHeader("Authorization", "Bearer $accessToken")
                .post(multipart.toByteArray(Charsets.UTF_8).toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
                .build()
            val created = httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        GoogleApiHttpException(response.code, parseGoogleApiError(response.code, body, "تعذر رفع مرجع الجرد الشهري"))
                    )
                }
                val file = JSONObject(body)
                CloudMonthlyReportReference(
                    id = file.optString("id"),
                    name = cleanName,
                    category = category,
                    categoryKey = categoryKey,
                    month = month,
                    year = year,
                    userEmail = accountEmail,
                    updatedAtMillis = parseIsoTimestampMillis(file.optString("modifiedTime")),
                    revision = revision.coerceAtLeast(0L)
                )
            }
            // Replace only the prior reference for this exact category + month + year.
            // A report is uniquely identified by its category, name, month and year.
            // Keeping the name in this key prevents saving one report from deleting a
            // different report that belongs to the same month and category.
            val obsolete = existing.filter {
                it.id != created.id &&
                    it.categoryKey.equals(categoryKey, ignoreCase = true) &&
                    it.name.equals(cleanName, ignoreCase = true) &&
                    it.month == month && it.year == year
            }
            for (old in obsolete) deleteCloudBackup(accessToken, old.id).getOrThrow()
            Result.success(created)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun downloadMonthlyReportReference(accessToken: String, fileId: String): Result<String> =
        downloadBackupJson(accessToken, fileId)

    suspend fun deleteCloudBackup(
        accessToken: String,
        fileId: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            require(fileId.isNotBlank()) { "معرف النسخة غير صالح." }
            val request = Request.Builder()
                .url("$DRIVE_API_BASE/files/$fileId")
                .addHeader("Authorization", "Bearer $accessToken")
                .delete()
                .build()

            httpClient.newCall(request).execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        GoogleApiHttpException(
                            statusCode = response.code,
                            message = parseGoogleApiError(
                                statusCode = response.code,
                                body = respBody,
                                fallback = "تعذر حذف النسخة من Google Drive"
                            )
                        )
                    )
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun ensureBackupFolderId(@Suppress("UNUSED_PARAMETER") accessToken: String): Result<String> =
        Result.success("appDataFolder")

    private fun parseDriveFileToBackupItem(fileJson: JSONObject, fallbackEmail: String): CloudBackupItem {
        val props = fileJson.optJSONObject("appProperties")
        val fileNameFallback = fileJson.optString("name").removeSuffix(".json")
        val displayName = props?.optString(PROP_BACKUP_NAME)?.takeIf { it.isNotBlank() }
            ?: fileJson.optString("description").takeIf { it.isNotBlank() }
            ?: fileNameFallback

        return CloudBackupItem(
            id = fileJson.optString("id"),
            userEmail = props?.optString(PROP_USER_EMAIL)?.takeIf { it.isNotBlank() } ?: fallbackEmail,
            name = displayName,
            orgName = props?.optString(PROP_ORG_NAME).orEmpty(),
            appVersion = props?.optString(PROP_APP_VERSION).orEmpty().ifBlank { BuildConfig.VERSION_NAME },
            warehouseCount = props?.optString(PROP_WAREHOUSE_COUNT)?.toLongOrNull() ?: 0L,
            itemCount = props?.optString(PROP_ITEM_COUNT)?.toLongOrNull() ?: 0L,
            voucherCount = props?.optString(PROP_VOUCHER_COUNT)?.toLongOrNull() ?: 0L,
            sizeBytes = fileJson.optString("size").toLongOrNull() ?: 0L,
            createdAtMillis = parseIsoTimestampMillis(fileJson.optString("createdTime")),
            updatedAtMillis = parseIsoTimestampMillis(fileJson.optString("modifiedTime")),
            backupSetId = props?.optString(PROP_BACKUP_SET_ID).orEmpty(),
            backupSetTimestamp = props?.optString(PROP_BACKUP_SET_TIMESTAMP)?.toLongOrNull() ?: 0L,
            backupPartType = props?.optString(PROP_BACKUP_PART_TYPE).orEmpty(),
            backupPartTitle = props?.optString(PROP_BACKUP_PART_TITLE).orEmpty(),
            backupWarehouseId = props?.optString(PROP_BACKUP_WAREHOUSE_ID)?.toLongOrNull(),
            backupWarehouseName = props?.optString(PROP_BACKUP_WAREHOUSE_NAME).orEmpty(),
            backupPartIndex = props?.optString(PROP_BACKUP_PART_INDEX)?.toIntOrNull() ?: 0,
            backupPartCount = props?.optString(PROP_BACKUP_PART_COUNT)?.toIntOrNull() ?: 0
        )
    }

    private fun parseIsoTimestampMillis(iso: String): Long {
        if (iso.isBlank()) return 0L
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSX",
            "yyyy-MM-dd'T'HH:mm:ssX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'"
        )
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(iso)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return 0L
    }

    companion object {
        private const val DRIVE_API_BASE = "https://www.googleapis.com/drive/v3"
        private const val DRIVE_UPLOAD_BASE = "https://www.googleapis.com/upload/drive/v3"
        private const val BACKUP_FOLDER_NAME = "SmartInventoryBackups"

        private const val PROP_TYPE = "backupType"
        private const val PROP_TYPE_VALUE = "smart_inventory_backup"
        private const val PROP_BACKUP_NAME = "backupName"
        private const val PROP_USER_EMAIL = "userEmail"
        private const val PROP_ORG_NAME = "orgName"
        private const val PROP_APP_VERSION = "appVersion"
        private const val PROP_WAREHOUSE_COUNT = "warehouseCount"
        private const val PROP_ITEM_COUNT = "itemCount"
        private const val PROP_VOUCHER_COUNT = "voucherCount"
        private const val PROP_BACKUP_SET_ID = "backupSetId"
        private const val PROP_BACKUP_SET_TIMESTAMP = "backupSetTimestamp"
        private const val PROP_BACKUP_PART_TYPE = "backupPartType"
        private const val PROP_BACKUP_PART_TITLE = "backupPartTitle"
        private const val PROP_BACKUP_WAREHOUSE_ID = "backupWarehouseId"
        private const val PROP_BACKUP_WAREHOUSE_NAME = "backupWarehouseName"
        private const val PROP_BACKUP_PART_INDEX = "backupPartIndex"
        private const val PROP_BACKUP_PART_COUNT = "backupPartCount"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private fun defaultDriveHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .writeTimeout(45, TimeUnit.SECONDS)
                .build()
        }
    }
}
