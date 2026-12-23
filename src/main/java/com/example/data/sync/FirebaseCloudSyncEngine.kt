package com.example.data.sync

import android.content.Context
import android.net.ConnectivityManager
import com.example.data.cloud.CloudEntityRecord
import com.example.data.cloud.CloudEntityUpsert
import com.example.data.cloud.DevicePermissions
import com.example.data.cloud.LinkedSubDevice
import com.example.data.cloud.WarehousePermission
import com.example.data.model.OperationAuditLog
import com.example.data.preferences.UserPreferencesManager
import com.example.data.repository.InventoryRepository
import com.example.util.SecurityUtils
import com.google.firebase.Timestamp
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Date
import java.util.UUID

data class CloudPairingInfo(
    val workspaceId: String,
    val deviceSlotId: String,
    val deviceName: String,
    val permissions: DevicePermissions
)

data class CloudJoinRequest(
    val uid: String,
    val email: String,
    val displayName: String,
    val deviceName: String,
    val installationId: String,
    val createdAtMillis: Long,
    val requestId: String = ""
)

data class CloudJoinTicket(
    val workspaceId: String,
    val ownerEmail: String
)

data class CloudSyncResult(
    val uploaded: Int,
    val downloaded: Int,
    val auditLogs: Int,
    val serverTimestamp: Long,
    val conflictsArchived: Int = 0
)

/** Firestore transport for multi-device collaboration. Room remains the operational database. */
class FirebaseCloudSyncEngine(
    context: Context,
    private val repository: InventoryRepository,
    private val preferences: UserPreferencesManager,
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    private val appContext = context.applicationContext
    private val syncMutex = Mutex()
    private val listenerRegistrations = mutableListOf<ListenerRegistration>()
    private var realtimeSyncJob: Job? = null

    // Categories and measurement units are now owned by the Supabase workspace.
    // The legacy Firestore transport must never re-import its stale copies.
    private val supabaseManagedCatalogTypes = setOf("category", "unit", "smaller_unit")
    private val supabaseManagedCatalogPrefixes = listOf("category_", "unit_", "smaller_unit_")

    private fun workspaceRef(workspaceId: String) =
        firestore.collection("workspaces").document(workspaceId)

    private fun mainWorkspaceRegistryRef() =
        firestore.collection("system").document("mainWorkspace")

    private fun stateFile(workspaceId: String, installationId: String): File {
        val key = sha256("$workspaceId:$installationId").take(24)
        return File(appContext.noBackupFilesDir, "cloud-sync-$key.json")
    }

    private data class SyncState(
        val hashes: MutableMap<String, String> = linkedMapOf(),
        var lastRecordsUpdatedAt: Long = 0L,
        var lastAuditTimestamp: Long = 0L,
        val uploadedAuditIds: MutableSet<String> = linkedSetOf()
    )

    private fun readState(file: File): SyncState {
        if (!file.exists()) return SyncState()
        return runCatching {
            val json = JSONObject(file.readText())
            val hashesJson = json.optJSONObject("hashes") ?: JSONObject()
            val hashes = linkedMapOf<String, String>()
            val keys = hashesJson.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                hashes[key] = hashesJson.optString(key)
            }
            val uploaded = linkedSetOf<String>()
            val uploadedJson = json.optJSONArray("uploadedAuditIds")
            if (uploadedJson != null) {
                for (index in 0 until uploadedJson.length()) {
                    uploadedJson.optString(index).takeIf(String::isNotBlank)?.let(uploaded::add)
                }
            }
            SyncState(
                hashes = hashes,
                lastRecordsUpdatedAt = json.optLong("lastRecordsUpdatedAt", 0L),
                lastAuditTimestamp = json.optLong("lastAuditTimestamp", 0L),
                uploadedAuditIds = uploaded
            )
        }.getOrDefault(SyncState())
    }

    private fun writeState(file: File, state: SyncState) {
        val hashes = JSONObject()
        state.hashes.forEach { (key, value) -> hashes.put(key, value) }
        val uploaded = org.json.JSONArray()
        state.uploadedAuditIds.forEach { id -> uploaded.put(id) }
        val json = JSONObject()
            .put("hashes", hashes)
            .put("lastRecordsUpdatedAt", state.lastRecordsUpdatedAt)
            .put("lastAuditTimestamp", state.lastAuditTimestamp)
            .put("uploadedAuditIds", uploaded)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun canonical(value: Any?): String = when (value) {
        null -> "null"
        is Map<*, *> -> value.entries
            .filter { it.key is String }
            .sortedBy { it.key as String }
            .joinToString(prefix = "{", postfix = "}") { (k, v) -> "${k}:${canonical(v)}" }
        is List<*> -> value.joinToString(prefix = "[", postfix = "]") { canonical(it) }
        is Number -> value.toString()
        is Boolean -> value.toString()
        else -> value.toString()
    }

    private fun signature(record: CloudEntityUpsert): String =
        sha256("${record.entityType}|${record.localId}|${record.isDeleted}|${canonical(record.payload)}")

    private fun signature(record: CloudEntityRecord): String =
        sha256("${record.entityType}|${record.localId}|${record.isDeleted}|${canonical(record.payload)}")

    private fun recordFromDocument(id: String, data: Map<String, Any?>): CloudEntityRecord {
        @Suppress("UNCHECKED_CAST")
        val payload = data["payload"] as? Map<String, Any?> ?: emptyMap()
        return CloudEntityRecord(
            id = id,
            workspaceId = data["workspaceId"] as? String ?: "",
            entityType = data["entityType"] as? String ?: "",
            localId = (data["localId"] as? Number)?.toLong() ?: 0L,
            payload = payload,
            updatedByUid = data["updatedByUid"] as? String ?: "",
            isDeleted = data["isDeleted"] as? Boolean ?: false
        )
    }

    private fun recordToMap(
        workspaceId: String,
        record: CloudEntityRecord,
        uid: String,
        installationId: String
    ): Map<String, Any?> = mapOf(
        "workspaceId" to workspaceId,
        "entityType" to record.entityType,
        "localId" to record.localId,
        "payload" to record.payload,
        "updatedByUid" to uid,
        "updatedByDeviceId" to installationId,
        "isDeleted" to record.isDeleted,
        "updatedAt" to FieldValue.serverTimestamp()
    )

    private fun localToRecord(record: CloudEntityUpsert, workspaceId: String, uid: String) =
        CloudEntityRecord(
            id = record.docId,
            workspaceId = workspaceId,
            entityType = record.entityType,
            localId = record.localId,
            payload = record.payload,
            updatedByUid = uid,
            isDeleted = record.isDeleted
        )

    private suspend fun requireUserUid(): String =
        auth.currentUser?.uid ?: throw IllegalStateException("يجب تسجيل الدخول بحساب Google أولاً")

    /**
     * Firestore may remain explicitly disabled after a transient network transition.
     * Re-enable its transport before operations that must reach the server.
     */
    private fun firestoreReadFailure(stage: String, error: FirebaseFirestoreException): IllegalStateException {
        val rootCause = generateSequence<Throwable>(error) { it.cause }
            .mapNotNull { it.message?.takeIf(String::isNotBlank) }
            .distinct()
            .take(3)
            .joinToString(" ← ")
        val detail = when (error.code) {
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "تعذر الوصول إلى خادم Firestore في خطوة: $stage. تفاصيل SDK: ${rootCause.ifBlank { error.code.name }}"
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "رفضت قواعد Firestore العملية في خطوة: $stage. تحقق من نشر قواعد firestore.rules."
            FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                "جلسة Firebase غير صالحة أو انتهى تسجيل الدخول. سجّل الدخول مجدداً."
            FirebaseFirestoreException.Code.NOT_FOUND ->
                "قاعدة بيانات Firestore أو المستند المطلوب غير موجود في المشروع الحالي. التفاصيل: ${rootCause}"
            else ->
                "فشل اتصال Firestore في خطوة: $stage (${error.code}). ${rootCause.ifBlank { "لا توجد تفاصيل إضافية" }}"
        }
        return IllegalStateException(detail, error)
    }

    /**
     * Independent HTTPS probe. A 4xx response still proves DNS/TLS/HTTPS reachability;
     * the response body helps distinguish a missing database from a blocked endpoint.
     */
    suspend fun diagnoseFirestoreEndpoint(): String = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val projectId = FirebaseApp.getInstance().options.projectId
                ?: throw IllegalStateException("لم يتم العثور على projectId في إعداد Firebase")
            val probeUrl = URL(
                "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)"
            )
            connection = (probeUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                useCaches = false
                setRequestProperty("Accept", "application/json")
            }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val body = stream?.bufferedReader()?.use { it.readText() }?.take(700).orEmpty()
            val normalized = body.lowercase()
            when {
                status == 401 ->
                    "فحص HTTPS ناجح: وصل الهاتف إلى firestore.googleapis.com (HTTP 401 متوقع دون تسجيل دخول في اختبار الشبكة)."
                status == 403 && ("service_disabled" in normalized || "has not been used" in normalized) ->
                    "وصل الهاتف إلى Google، لكن Firestore API غير مفعّلة في المشروع $projectId. فعّل Cloud Firestore API من Google Cloud Console. رد الخادم: $body"
                status == 404 && ("database" in normalized && ("not found" in normalized || "does not exist" in normalized)) ->
                    "وصل الهاتف إلى Google، لكن قاعدة Firestore الافتراضية (default) غير موجودة في المشروع $projectId. أنشئ Cloud Firestore Database. رد الخادم: $body"
                status in 200..499 ->
                    "فحص HTTPS ناجح: وصل الهاتف إلى firestore.googleapis.com (HTTP $status). هذا يثبت وصول HTTPS ولا يثبت نجاح قناة Firestore SDK. رد الخادم: $body"
                else ->
                    "وصل الهاتف إلى firestore.googleapis.com لكن الخادم أعاد HTTP $status. رد الخادم: $body"
            }
        } catch (error: Exception) {
            val root = generateSequence<Throwable>(error) { it.cause }
                .mapNotNull { it.message?.takeIf(String::isNotBlank) }
                .distinct()
                .take(4)
                .joinToString(" ← ")
            "فشل اتصال HTTPS بعنوان Firestore قبل الوصول إلى الخادم. السبب: ${root.ifBlank { error.javaClass.simpleName }}"
        } finally {
            connection?.disconnect()
        }
    }

    private suspend fun ensureFirestoreNetwork() {
        try {
            firestore.enableNetwork().await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val detail = error.localizedMessage ?: error.javaClass.simpleName
            throw IllegalStateException(
                "تعذر تفعيل اتصال Firebase: $detail",
                error
            )
        }
    }

    suspend fun ensureMainWorkspace(): String {
        val user = auth.currentUser
            ?: throw IllegalStateException("يجب تسجيل الدخول بحساب Google أولاً")
        val uid = user.uid
        val ownerEmail = user.email?.trim()?.lowercase()
            ?: throw IllegalStateException("حساب Firebase الحالي لا يحتوي على بريد إلكتروني")
        ensureFirestoreNetwork()

        val localWorkspaceId = preferences.ensureWorkspaceCode()
        val freshWorkspaceId = SecurityUtils.generateWorkspaceCode()
        val installId = preferences.getOrCreateInstallationId()
        val registryRef = mainWorkspaceRegistryRef()
        val ownerDirectoryRef = firestore.collection("accountDirectory").document(sha256(ownerEmail))
        val ownerDirectory = ownerDirectoryRef.get(Source.SERVER).await()
        val directoryOwnerUid = ownerDirectory.getString("ownerUid").orEmpty()
        val directoryWorkspaceId = ownerDirectory.getString("workspaceId").orEmpty()
        if (ownerDirectory.exists()) {
            check(directoryOwnerUid == uid && directoryWorkspaceId.isNotBlank()) {
                "هذا البريد مرتبط بحساب Firebase آخر. لا يمكن استخدامه لإنشاء مساحة رئيسية."
            }
        }

        // The singleton is authoritative while its workspace root still exists.
        // If the root was deleted, the first authenticated user to initialize
        // the app atomically claims a fresh workspace ID and becomes its owner.
        val preferredWorkspaceId = directoryWorkspaceId.ifBlank { localWorkspaceId }
        val workspaceId = firestore.runTransaction { transaction ->
            val registry = transaction.get(registryRef)
            if (registry.exists()) {
                val oldWorkspaceId = registry.getString("workspaceId").orEmpty()
                check(oldWorkspaceId.isNotBlank()) {
                    "سجل المالك موجود لكنه لا يحتوي على معرّف مساحة العمل."
                }
                val oldWorkspace = transaction.get(workspaceRef(oldWorkspaceId))
                if (oldWorkspace.exists()) {
                    check(registry.getString("ownerUid") == uid &&
                        oldWorkspace.getString("ownerUid") == uid) {
                        "هذه المساحة السحابية مملوكة لحساب آخر."
                    }
                    check(directoryWorkspaceId.isBlank() || directoryWorkspaceId == oldWorkspaceId) {
                        "دليل البريد لا يطابق مساحة العمل الرئيسية."
                    }
                    oldWorkspaceId
                } else {
                    // Workspace root was deleted. Ensure the new ID is unused
                    // before atomically transferring the singleton to this account.
                    val freshWorkspace = transaction.get(workspaceRef(freshWorkspaceId))
                    check(!freshWorkspace.exists()) {
                        "تعذر إنشاء مساحة جديدة بسبب تعارض معرّف مساحة العمل. أعد المحاولة."
                    }
                    transaction.update(
                        registryRef,
                        mapOf(
                            "ownerUid" to uid,
                            "ownerEmail" to ownerEmail,
                            "ownerDirectoryId" to sha256(ownerEmail),
                            "workspaceId" to freshWorkspaceId,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "schemaVersion" to 1
                        )
                    )
                    freshWorkspaceId
                }
            } else {
                val previousWorkspace = transaction.get(workspaceRef(preferredWorkspaceId))
                val chosenWorkspaceId = if (previousWorkspace.exists()) {
                    check(previousWorkspace.getString("ownerUid") == uid) {
                        "معرّف مساحة العمل مرتبط بحساب آخر؛ أوقفنا التهيئة لحماية البيانات."
                    }
                    preferredWorkspaceId
                } else {
                    // No singleton and no workspace root: this is a clean bootstrap.
                    // Firestore transaction serialization makes only the first user
                    // able to establish the singleton.
                    val freshWorkspace = transaction.get(workspaceRef(freshWorkspaceId))
                    check(!freshWorkspace.exists()) {
                        "تعذر إنشاء مساحة جديدة بسبب تعارض معرّف مساحة العمل. أعد المحاولة."
                    }
                    freshWorkspaceId
                }
                transaction.set(
                    registryRef,
                    mapOf(
                        "ownerUid" to uid,
                        "ownerEmail" to ownerEmail,
                        "ownerDirectoryId" to sha256(ownerEmail),
                        "workspaceId" to chosenWorkspaceId,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "schemaVersion" to 1
                    )
                )
                chosenWorkspaceId
            }
        }.await()

        preferences.setCanonicalWorkspaceCode(workspaceId)
        val ref = workspaceRef(workspaceId)
        val orgName = preferences.orgNameFlow.first()

        ref.set(
            mapOf(
                "workspaceId" to workspaceId,
                "ownerUid" to uid,
                "mainInstallationId" to installId,
                "orgName" to orgName,
                "schemaVersion" to 1,
                "updatedAt" to FieldValue.serverTimestamp()
            ),
            SetOptions.merge()
        ).await()

        ownerDirectoryRef.set(
            mapOf(
                "email" to ownerEmail,
                "ownerUid" to uid,
                "workspaceId" to workspaceId,
                "ownerName" to (user.displayName ?: ""),
                "status" to "ACTIVE",
                "updatedAt" to FieldValue.serverTimestamp()
            ),
            SetOptions.merge()
        ).await()

        ref.collection("members").document(uid).set(
            mapOf(
                "uid" to uid,
                "role" to "MAIN",
                "status" to "ACTIVE",
                "deviceName" to "الجهاز الرئيسي",
                "installationId" to installId,
                "online" to true,
                "lastSeenAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ),
            SetOptions.merge()
        ).await()

        return workspaceId
    }

    /** Submit a device-account request addressed to the main user's Firebase email. */
    suspend fun submitAccountJoinRequest(
        ownerEmailInput: String,
        deviceNameInput: String,
        installationId: String
    ): CloudJoinTicket {
        ensureFirestoreNetwork()
        val user = auth.currentUser ?: throw IllegalStateException("سجّل الدخول إلى Firebase بحساب الجهاز الفرعي أولاً")
        val ownerEmail = ownerEmailInput.trim().lowercase()
        require(ownerEmail.contains("@") && ownerEmail.contains(".")) { "أدخل بريد المستخدم الرئيسي بشكل صحيح" }
        val directory = try {
            firestore.collection("accountDirectory").document(sha256(ownerEmail)).get(Source.SERVER).await()
        } catch (error: FirebaseFirestoreException) {
            throw firestoreReadFailure("البحث عن بريد المستخدم الرئيسي", error)
        }
        check(directory.exists() && directory.getString("status") == "ACTIVE") {
            "لم يتم العثور على مساحة عمل مرتبطة بهذا البريد. تأكد أن المستخدم الرئيسي فتح التطبيق وسجّل الدخول مرة واحدة."
        }
        val workspaceId = directory.getString("workspaceId").orEmpty()
        val ownerUid = directory.getString("ownerUid").orEmpty()
        check(workspaceId.isNotBlank() && ownerUid.isNotBlank() && ownerUid != user.uid) {
            "البريد المدخل لا يشير إلى حساب رئيسي صالح"
        }
        val deviceName = deviceNameInput.trim().ifBlank {
            user.displayName?.takeIf { it.isNotBlank() } ?: "جهاز فرعي"
        }
        val requestRef = workspaceRef(workspaceId).collection("joinRequests").document(user.uid)
        // One idempotent write: no preliminary read is needed to create or
        // safely resubmit a pending/rejected request for this authenticated UID.
        try {
            requestRef.set(
                mapOf(
                    "requesterUid" to user.uid,
                    "requesterEmail" to (user.email ?: ""),
                    "requesterName" to (user.displayName ?: deviceName),
                    "deviceName" to deviceName,
                    "installationId" to installationId,
                    "ownerUid" to ownerUid,
                    "ownerEmail" to ownerEmail,
                    "status" to "PENDING",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
        } catch (error: FirebaseFirestoreException) {
            throw firestoreReadFailure("إرسال طلب الانضمام", error)
        }
        return CloudJoinTicket(workspaceId, ownerEmail)
    }

    suspend fun getPendingAccountJoinRequests(): List<CloudJoinRequest> {
        // The owner workspace is initialized once by refreshMainServerInfo().
        // Do not bootstrap it again from this read-only request-list operation.
        val workspaceId = preferences.workspaceCodeFlow.first()
        check(workspaceId.isNotBlank()) { "لم يتم إنشاء مساحة العمل الرئيسية بعد" }
        ensureFirestoreNetwork()
        val snapshot = try {
            workspaceRef(workspaceId).collection("joinRequests")
                .whereEqualTo("status", "PENDING")
                .get(Source.SERVER).await()
        } catch (error: FirebaseFirestoreException) {
            throw firestoreReadFailure("تحميل طلبات انضمام الأجهزة", error)
        }
        return snapshot.documents.map { doc ->
                CloudJoinRequest(
                    uid = doc.getString("requesterUid") ?: doc.id,
                    email = doc.getString("requesterEmail").orEmpty(),
                    displayName = doc.getString("requesterName").orEmpty(),
                    deviceName = doc.getString("deviceName").orEmpty(),
                    installationId = doc.getString("installationId").orEmpty(),
                    createdAtMillis = doc.getTimestamp("createdAt")?.toDate()?.time ?: 0L
                )
            }
    }

    suspend fun approveAccountJoinRequest(
        requesterUid: String,
        slotId: String,
        permissions: DevicePermissions
    ) {
        val ownerUid = requireUserUid()
        val workspaceId = ensureMainWorkspace()
        val workspace = workspaceRef(workspaceId)
        val requestRef = workspace.collection("joinRequests").document(requesterUid)
        val request = requestRef.get().await()
        check(request.exists() && request.getString("status") == "PENDING") {
            "طلب الاعتماد لم يعد متاحاً أو تمت معالجته مسبقاً"
        }
        check(request.getString("ownerUid") == ownerUid) { "هذا الطلب ليس موجهاً إلى حسابك" }
        val memberRef = workspace.collection("members").document(requesterUid)
        val previousMember = memberRef.get().await()
        // The Firebase UID represents the same logical sub-device across unlink/relink.
        // Preserve its original display name so historical local audit rows continue to
        // match the sub-device's AuditLogScreen filter after reconnection.
        val deviceName = previousMember.getString("deviceName").orEmpty()
            .ifBlank { request.getString("deviceName").orEmpty().ifBlank { "جهاز فرعي" } }
        val installationId = request.getString("installationId").orEmpty()
        memberRef.set(
            mapOf(
                "uid" to requesterUid,
                "role" to "SUB",
                "status" to "ACTIVE",
                "deviceSlotId" to slotId,
                "deviceName" to deviceName,
                "installationId" to installationId,
                "permissions" to permissionsMap(permissions.copy(isMainDevice = false, isKicked = false)),
                "online" to false,
                "approvedAt" to FieldValue.serverTimestamp(),
                "lastSeenAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        requestRef.update(
            "status", "APPROVED",
            "deviceSlotId", slotId,
            "approvedAt", FieldValue.serverTimestamp(),
            "updatedAt", FieldValue.serverTimestamp()
        ).await()
    }

    suspend fun checkAccountJoinRequest(workspaceId: String, requesterUid: String): Map<String, Any?> {
        ensureFirestoreNetwork()
        val snapshot = try {
            workspaceRef(workspaceId).collection("joinRequests").document(requesterUid).get(Source.SERVER).await()
        } catch (error: FirebaseFirestoreException) {
            throw firestoreReadFailure("قراءة حالة طلب الانضمام", error)
        }
        return snapshot.data ?: emptyMap()
    }

    suspend fun getApprovedAccountJoinInfo(workspaceId: String, requesterUid: String): CloudPairingInfo {
        ensureFirestoreNetwork()
        val workspace = workspaceRef(workspaceId)
        val request = try {
            workspace.collection("joinRequests").document(requesterUid).get(Source.SERVER).await()
        } catch (error: FirebaseFirestoreException) {
            throw firestoreReadFailure("التحقق من اعتماد الجهاز", error)
        }
        check(request.exists() && request.getString("status") == "APPROVED") {
            "لم يعتمد المستخدم الرئيسي هذا الحساب بعد"
        }
        val member = try {
            workspace.collection("members").document(requesterUid).get(Source.SERVER).await()
        } catch (error: FirebaseFirestoreException) {
            throw firestoreReadFailure("تحميل عضوية الجهاز المعتمد", error)
        }
        check(member.exists() && member.getString("status") == "ACTIVE") {
            "تمت الموافقة لكن عضوية الجهاز لم تُفعّل. تواصل مع المستخدم الرئيسي."
        }
        val permissions = permissionsFromMap(member.get("permissions") as? Map<*, *> ?: emptyMap<String, Any?>())
        return CloudPairingInfo(
            workspaceId = workspaceId,
            deviceSlotId = member.getString("deviceSlotId").orEmpty(),
            deviceName = member.getString("deviceName").orEmpty(),
            permissions = permissions
        )
    }

    suspend fun createPairingInvite(slot: LinkedSubDevice, plainPassword: String): String {
        val uid = requireUserUid()
        val workspaceId = ensureMainWorkspace()
        val inviteHash = SecurityUtils.computeInviteHash(workspaceId, plainPassword)
        val expiry = Date(System.currentTimeMillis() + 30L * 60L * 1000L)
        workspaceRef(workspaceId).collection("pairingInvites").document(inviteHash).set(
            mapOf(
                "workspaceId" to workspaceId,
                "ownerUid" to uid,
                "deviceSlotId" to slot.id,
                "deviceName" to slot.deviceName,
                "passwordSalt" to slot.passwordSalt,
                "passwordHash" to slot.passwordHash,
                "permissions" to permissionsMap(slot.toPermissions()),
                "status" to "PENDING",
                "expiresAt" to Timestamp(expiry),
                "createdAt" to FieldValue.serverTimestamp()
            )
        ).await()
        return inviteHash
    }

    suspend fun joinWithInvite(
        workspaceIdInput: String,
        plainPassword: String,
        installationId: String
    ): CloudPairingInfo {
        val uid = requireUserUid()
        ensureFirestoreNetwork()
        val workspaceId = workspaceIdInput.trim().uppercase()
        require(workspaceId.isNotBlank() && plainPassword.isNotBlank()) {
            "أدخل رمز مساحة العمل وكلمة المرور"
        }
        val inviteHash = SecurityUtils.computeInviteHash(workspaceId, plainPassword)
        val ref = workspaceRef(workspaceId)
        val inviteRef = ref.collection("pairingInvites").document(inviteHash)
        val invite = inviteRef.get().await()
        if (!invite.exists()) throw IllegalArgumentException("رمز الربط أو كلمة المرور غير صحيحة")
        val status = invite.getString("status").orEmpty()
        val expiry = invite.getTimestamp("expiresAt")?.toDate()?.time ?: 0L
        val claimedBy = invite.getString("claimedByUid").orEmpty()
        if (expiry < System.currentTimeMillis()) {
            throw IllegalArgumentException("انتهت صلاحية رمز الربط. اطلب رمزاً جديداً من الجهاز الرئيسي.")
        }
        if (status != "PENDING" && !(status == "CLAIMED" && claimedBy == uid)) {
            throw IllegalArgumentException("تم استخدام رمز الربط أو إلغاؤه. اطلب رمزاً جديداً.")
        }
        val salt = invite.getString("passwordSalt").orEmpty()
        val expected = invite.getString("passwordHash").orEmpty()
        if (!SecurityUtils.verifyPassword(plainPassword, salt, expected)) {
            throw IllegalArgumentException("كلمة المرور غير صحيحة")
        }
        val slotId = invite.getString("deviceSlotId").orEmpty()
        val deviceName = invite.getString("deviceName").orEmpty()
        val permissionData = invite.get("permissions") as? Map<*, *> ?: emptyMap<String, Any?>()
        val permissions = permissionsFromMap(permissionData)

        val memberRef = ref.collection("members").document(uid)
        val existingMember = memberRef.get().await()
        if (!existingMember.exists()) {
            memberRef.set(
                mapOf(
                    "uid" to uid,
                    "role" to "SUB",
                    "status" to "ACTIVE",
                    "deviceSlotId" to slotId,
                    "deviceName" to deviceName,
                    "installationId" to installationId,
                    "inviteHash" to inviteHash,
                    "permissions" to permissionsMap(permissions),
                    "online" to true,
                    "lastSeenAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        } else {
            check(existingMember.getString("status") == "ACTIVE" &&
                existingMember.getString("deviceSlotId") == slotId) {
                "هذا الحساب مرتبط بجهاز موقوف أو مختلف. اطلب من الرئيسي إعادة تفعيل الجهاز أولاً."
            }
            memberRef.update(
                "online", true,
                "installationId", installationId,
                "lastSeenAt", FieldValue.serverTimestamp(),
                "updatedAt", FieldValue.serverTimestamp()
            ).await()
        }
        if (status == "PENDING") {
            inviteRef.set(
                mapOf(
                    "status" to "CLAIMED",
                    "claimedByUid" to uid,
                    "claimedAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
        }
        return CloudPairingInfo(workspaceId, slotId, deviceName, permissions)
    }

    suspend fun initializeNewSubDevice(workspaceId: String) = syncMutex.withLock {
        val uid = requireUserUid()
        ensureFirestoreNetwork()
        val member = workspaceRef(workspaceId).collection("members").document(uid).get().await()
        check(member.exists() && member.getString("status") == "ACTIVE") {
            "الجهاز غير معتمد في مساحة العمل"
        }
        val remote = workspaceRef(workspaceId).collection("records").get().await()
            .documents.map { recordFromDocument(it.id, it.data ?: emptyMap()) }
            .filterNot { it.entityType in supabaseManagedCatalogTypes }
        val localBeforePairing = repository.exportAllEntitiesForCloud()
            .filterNot { it.entityType in supabaseManagedCatalogTypes }
        val tombstonedIds = remote.filter { it.isDeleted }.map { it.id }.toSet()
        val localRecords = localBeforePairing
            .filterNot { it.docId in tombstonedIds }
            .map { localToRecord(it, workspaceId, uid) }
        val mergedForPairing = (localRecords.associateBy { it.id } +
            remote.filterNot { it.isDeleted }.associateBy { it.id }).values.toList()
        if (mergedForPairing.isNotEmpty()) {
            val result = repository.replaceDatabaseFromCloudEntitiesSafely(mergedForPairing)
            check(result.isSuccess) { result.exceptionOrNull()?.message ?: "تعذر دمج بيانات المخزون" }
        }
        val installId = preferences.getOrCreateInstallationId()
        val file = stateFile(workspaceId, installId)
        val state = SyncState()
        // Pairing is the one-time bootstrap: import the historical audit log and
        // persist its cursor so normal syncs only fetch newer audit entries.
        syncAuditLogs(workspaceId, state)
        repository.exportAllEntitiesForCloud().forEach { state.hashes[it.docId] = signature(it) }
        remote.filter { it.isDeleted }.forEach { state.hashes[it.id] = signature(it) }
        writeState(file, state)
        markPresence(workspaceId, uid, installId)
    }

    suspend fun updatePermissions(slotId: String, permissions: DevicePermissions) {
        val workspaceId = preferences.ensureWorkspaceCode()
        val ownerUid = requireUserUid()
        val ref = workspaceRef(workspaceId)
        val workspace = ref.get().await()
        check(workspace.getString("ownerUid") == ownerUid) { "تحديث الصلاحيات متاح للمالك فقط" }
        val matches = ref.collection("members").whereEqualTo("deviceSlotId", slotId).get().await()
        matches.documents.forEach { doc ->
            doc.reference.update(
                mapOf(
                    "permissions" to permissionsMap(permissions),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }
        val pendingInvites = ref.collection("pairingInvites")
            .whereEqualTo("deviceSlotId", slotId)
            .whereEqualTo("status", "PENDING")
            .get().await()
        pendingInvites.documents.forEach { doc ->
            doc.reference.update(
                "permissions", permissionsMap(permissions),
                "updatedAt", FieldValue.serverTimestamp()
            ).await()
        }
    }

    suspend fun setDeviceKicked(slotId: String, kicked: Boolean) {
        val workspaceId = preferences.ensureWorkspaceCode()
        val ownerUid = requireUserUid()
        val ref = workspaceRef(workspaceId)
        check(ref.get().await().getString("ownerUid") == ownerUid) { "إجراء الأجهزة متاح للمالك فقط" }
        val matches = ref.collection("members").whereEqualTo("deviceSlotId", slotId).get().await()
        matches.documents.forEach { doc ->
            doc.reference.update(
                mapOf(
                    "status" to if (kicked) "KICKED" else "ACTIVE",
                    "online" to false,
                    // Prevent a stale recent heartbeat from showing a kicked device as online.
                    "lastSeenAt" to FieldValue.delete(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }
        val invites = ref.collection("pairingInvites").whereEqualTo("deviceSlotId", slotId).get().await()
        invites.documents.forEach { doc ->
            val currentStatus = doc.getString("status").orEmpty()
            if (kicked && currentStatus == "PENDING") {
                doc.reference.update("status", "SUSPENDED", "updatedAt", FieldValue.serverTimestamp()).await()
            } else if (!kicked && matches.documents.isEmpty() && currentStatus == "SUSPENDED") {
                doc.reference.update(
                    "status", "PENDING",
                    "expiresAt", Timestamp(Date(System.currentTimeMillis() + 30L * 60L * 1000L)),
                    "updatedAt", FieldValue.serverTimestamp()
                ).await()
            }
        }
    }

    suspend fun removeDeviceSlot(slotId: String) {
        val workspaceId = preferences.ensureWorkspaceCode()
        val ownerUid = requireUserUid()
        val ref = workspaceRef(workspaceId)
        check(ref.get().await().getString("ownerUid") == ownerUid) { "إزالة الجهاز متاحة للمالك فقط" }
        val matches = ref.collection("members").whereEqualTo("deviceSlotId", slotId).get().await()
        matches.documents.forEach { doc ->
            doc.reference.update(
                "status", "REVOKED", "online", false, "updatedAt", FieldValue.serverTimestamp()
            ).await()
        }
        val invites = ref.collection("pairingInvites").whereEqualTo("deviceSlotId", slotId).get().await()
        invites.documents.forEach { doc ->
            if (doc.getString("status") == "PENDING" || doc.getString("status") == "SUSPENDED") {
                doc.reference.update("status", "REVOKED", "updatedAt", FieldValue.serverTimestamp()).await()
            }
        }
    }

    suspend fun unlinkCurrentDevice() {
        val uid = requireUserUid()
        val workspaceId = preferences.workspaceCodeFlow.first()
        if (workspaceId.isBlank()) return
        val memberRef = workspaceRef(workspaceId).collection("members").document(uid)
        val member = memberRef.get().await()
        if (member.exists() && member.getString("role") == "SUB") {
            memberRef.update(
                mapOf(
                    "status" to "UNLINKED",
                    "online" to false,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }
    }

    suspend fun isSubDeviceOnline(slotId: String, freshForMillis: Long = 90_000L): Boolean {
        val workspaceId = preferences.workspaceCodeFlow.first()
        if (workspaceId.isBlank()) return false
        val members = workspaceRef(workspaceId).collection("members")
            .whereEqualTo("deviceSlotId", slotId)
            .whereEqualTo("status", "ACTIVE")
            .get().await()
        val lastSeen = members.documents.firstOrNull()?.getTimestamp("lastSeenAt")?.toDate()?.time ?: 0L
        return lastSeen > 0L && System.currentTimeMillis() - lastSeen <= freshForMillis
    }


    /**
     * Main-device safety gate: every active sub-device assigned to one of these
     * warehouses must receive the operation request within ten seconds.
     * No inventory mutation is performed by this method.
     */
    suspend fun awaitSubDeviceReceipt(warehouseIds: Set<Long>, operationTitle: String) {
        if (preferences.deviceRoleFlow.first().name != "MAIN" || warehouseIds.isEmpty()) return
        ensureFirestoreNetwork()
        check(hasNetworkConnection()) { "تعذر اعتماد العملية: لا يوجد اتصال بالإنترنت للتحقق من استلام الجهاز الفرعي." }
        val workspaceId = preferences.workspaceCodeFlow.first()
        check(workspaceId.isNotBlank()) { "لا توجد مساحة عمل سحابية مرتبطة بهذا الجهاز." }
        val workspace = workspaceRef(workspaceId)
        val members = workspace.collection("members")
            .whereEqualTo("status", "ACTIVE").get().await().documents
        fun assignedWarehouses(member: com.google.firebase.firestore.DocumentSnapshot): Pair<Boolean, Set<Long>> {
            val permissions = member.get("permissions") as? Map<*, *> ?: emptyMap<String, Any?>()
            val allWarehouses = permissions["canViewAllWarehouses"] == true
            val fromDetailed = (permissions["warehousePermissions"] as? List<*>)?.mapNotNull { entry ->
                (entry as? Map<*, *>)?.get("warehouseId")?.toString()?.toLongOrNull()
            }.orEmpty()
            val fromLegacy = listOf(
                "canInwardWarehouseIds", "canDisburseWarehouseIds", "canTransferWarehouseIds",
                "canAdjustWarehouseIds", "canEditWarehouseIds", "canDeleteItemWarehouseIds",
                "canEditInventoryWarehouseIds", "canExcludeSerialUnitsWarehouseIds"
            ).flatMap { key -> (permissions[key] as? List<*>)?.mapNotNull { it.toString().toLongOrNull() }.orEmpty() }
            return allWarehouses to (fromDetailed + fromLegacy).toSet()
        }
        val relevantMembers = members.filter { member ->
            val (allWarehouses, assigned) = assignedWarehouses(member)
            allWarehouses || assigned.any { it in warehouseIds }
        }
        if (relevantMembers.isEmpty()) return
        val now = System.currentTimeMillis()
        val offlineMember = relevantMembers.firstOrNull { member ->
            val seen = member.getTimestamp("lastSeenAt")?.toDate()?.time ?: 0L
            seen <= 0L || now - seen > 90_000L || member.getBoolean("online") != true
        }
        if (offlineMember != null) {
            throw IllegalStateException("لم يتم اعتماد العملية: المستخدم الفرعي المرتبط بالمخزن غير متصل الآن. لم يتم تغيير رصيد المخزون.")
        }
        val targets = relevantMembers
        val requestCollection = workspace.collection("operationRequests")
        val requestRefs = targets.map { member ->
            val ref = requestCollection.document(UUID.randomUUID().toString())
            ref.set(mapOf(
                "workspaceId" to workspaceId,
                "targetUid" to member.id,
                "targetDeviceName" to (member.getString("deviceName") ?: "الجهاز الفرعي"),
                "operationTitle" to operationTitle,
                "warehouseIds" to warehouseIds.toList(),
                "status" to "PENDING",
                "createdAt" to FieldValue.serverTimestamp(),
                "expiresAt" to Timestamp(Date(System.currentTimeMillis() + 10_000L))
            )).await()
            ref
        }
        val deadline = System.currentTimeMillis() + 10_000L
        try {
            while (System.currentTimeMillis() < deadline) {
                val states = requestRefs.map { it.get().await().getString("status").orEmpty() }
                if (states.all { it == "RECEIVED" }) return
                if (states.any { it == "REJECTED" || it == "EXPIRED" }) break
                delay(250L)
            }
            throw IllegalStateException("أُلغيت العملية: لم يؤكد الجهاز الفرعي استلام الطلب خلال 10 ثوانٍ. لم يتم تغيير رصيد المخزون.")
        } finally {
            requestRefs.forEach { ref ->
                runCatching { ref.update("status", "CLOSED", "closedAt", FieldValue.serverTimestamp()).await() }
            }
        }
    }

    suspend fun heartbeat() {
        val uid = requireUserUid()
        ensureFirestoreNetwork()
        val role = preferences.deviceRoleFlow.first()
        val workspaceId = preferences.workspaceCodeFlow.first().ifBlank { preferences.ensureWorkspaceCode() }
        check(workspaceId.isNotBlank()) { "لا توجد مساحة عمل سحابية مرتبطة بهذا الجهاز" }
        val memberRef = workspaceRef(workspaceId).collection("members").document(uid)
        if (role.name != "MAIN") {
            val member = memberRef.get().await()
            if (!member.exists()) throw IllegalStateException("عضوية هذا الجهاز غير مسجلة في السحابة")
            val status = member.getString("status").orEmpty()
            if (status != "ACTIVE") {
                if (status == "KICKED" || status == "REVOKED" || status == "UNLINKED") {
                    repository.clearAllUserData(preserveAuditLogs = false)
                    preferences.markSubDeviceKicked()
                    throw IllegalStateException("تم إيقاف ارتباط هذا الجهاز من المستخدم الرئيسي")
                }
                throw IllegalStateException("حالة ارتباط هذا الجهاز غير نشطة")
            }
            val permissions = permissionsFromMap(
                member.get("permissions") as? Map<*, *> ?: emptyMap<String, Any?>()
            )
            preferences.updateSubDevicePermissions(permissions)
        }
        markPresence(workspaceId, uid, preferences.getOrCreateInstallationId())
        if (role.name == "MAIN") {
            refreshMainDevicePresence(workspaceId, true)
        }
    }

    suspend fun startRealtimeListeners(
        scope: CoroutineScope,
        onError: (String) -> Unit
    ) {
        stopRealtimeListeners()
        val uid = requireUserUid()
        val role = preferences.deviceRoleFlow.first()
        val workspaceId = preferences.workspaceCodeFlow.first().ifBlank {
            if (role.name == "MAIN") ensureMainWorkspace() else ""
        }
        check(workspaceId.isNotBlank()) { "لا توجد مساحة عمل سحابية مرتبطة بهذا الجهاز" }
        val workspace = workspaceRef(workspaceId)
        val installationId = preferences.getOrCreateInstallationId()
        val lastSecurityState = linkedMapOf<String, String>()
        val syncState = readState(stateFile(workspaceId, installationId))
        var firstRecordsSnapshot = true
        var firstAuditSnapshot = true

        fun requestSync(reason: String) {
            // Coalesce record and audit notifications into one full reconciliation.
            realtimeSyncJob?.cancel()
            realtimeSyncJob = scope.launch {
                delay(1_500L)
                runCatching { syncOnce() }
                    .onFailure { error ->
                        val message = error.localizedMessage ?: "فشلت المزامنة السحابية"
                        onError(reason + ": " + message)
                    }
            }
        }

        // Avoid a historical collection download from the listener on startup.
        // syncOnce performs the single bootstrap read; this listener watches future writes.
        val recordsListenerCursor = maxOf(syncState.lastRecordsUpdatedAt, System.currentTimeMillis())
        val changedRecordsQuery = workspace.collection("records")
            .whereGreaterThan("updatedAt", Timestamp(Date(recordsListenerCursor)))
            .orderBy("updatedAt")
        listenerRegistrations += changedRecordsQuery
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    onError(error.localizedMessage ?: "انقطع مستمع بيانات المخزون")
                } else if (snapshot != null) {
                    if (firstRecordsSnapshot) {
                        firstRecordsSnapshot = false
                    } else if (snapshot.documentChanges.isNotEmpty()) {
                        requestSync("تحديث بيانات المخزون")
                    }
                }
            }

        val auditListenerCursor = maxOf(syncState.lastAuditTimestamp, System.currentTimeMillis())
        val changedAuditQuery = workspace.collection("auditLogs")
            .whereGreaterThan("timestamp", auditListenerCursor)
            .orderBy("timestamp")
        listenerRegistrations += changedAuditQuery
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    onError(error.localizedMessage ?: "انقطع مستمع سجل العمليات")
                } else if (snapshot != null) {
                    if (firstAuditSnapshot) {
                        firstAuditSnapshot = false
                    } else if (snapshot.documentChanges.isNotEmpty()) {
                        requestSync("تحديث سجل العمليات")
                    }
                }
            }


        if (role.name != "MAIN") {
            listenerRegistrations += workspace.collection("operationRequests")
                .whereEqualTo("targetUid", uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        onError(error.localizedMessage ?: "تعذر استقبال طلبات اعتماد العمليات")
                    } else {
                        snapshot?.documentChanges?.filter {
                            it.type.name == "ADDED" && it.document.getString("status") == "PENDING"
                        }?.forEach { change ->
                            change.document.reference.update(
                                mapOf(
                                    "status" to "RECEIVED",
                                    "receivedAt" to FieldValue.serverTimestamp(),
                                    "receivedByInstallationId" to installationId
                                )
                            ).addOnFailureListener { failure ->
                                onError(failure.localizedMessage ?: "تعذر تأكيد استلام طلب العملية")
                            }
                        }
                    }
                }
        }

        listenerRegistrations += workspace.collection("members").document(uid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    onError(error.localizedMessage ?: "تعذر متابعة صلاحيات الجهاز")
                } else if (snapshot != null && snapshot.exists()) {
                    val status = snapshot.getString("status").orEmpty()
                    val permissions = snapshot.get("permissions")
                    val securityState = sha256(status + "|" + canonical(permissions))
                    val previous = lastSecurityState.put("member", securityState)
                    if (previous != null && previous != securityState) {
                        if (role.name != "MAIN" && status in setOf("KICKED", "REVOKED", "UNLINKED")) {
                            // A kick is a security event, not a normal data refresh:
                            // verify it immediately so the local workspace is erased at once.
                            realtimeSyncJob?.cancel()
                            realtimeSyncJob = scope.launch {
                                runCatching { syncOnce() }
                                    .onFailure { failure ->
                                        onError(failure.localizedMessage ?: "تم إيقاف ارتباط هذا الجهاز")
                                    }
                            }
                        } else {
                            // Reactivation also triggers an immediate reconciliation that
                            // restores the previously retained workspace records and grants.
                            requestSync("تحديث الصلاحيات أو حالة الجهاز")
                        }
                    }
                }
            }
    }

    fun stopRealtimeListeners() {
        realtimeSyncJob?.cancel()
        realtimeSyncJob = null
        listenerRegistrations.forEach { registration -> registration.remove() }
        listenerRegistrations.clear()
    }

    suspend fun syncOnce(): CloudSyncResult = syncMutex.withLock {
        ensureFirestoreNetwork()
        if (!hasNetworkConnection()) {
            throw IllegalStateException("لا يوجد اتصال بالإنترنت حالياً. تم الاحتفاظ بالتعديلات محلياً وستعاد المحاولة تلقائياً.")
        }
        val uid = requireUserUid()
        val role = preferences.deviceRoleFlow.first()
        val workspaceId = preferences.workspaceCodeFlow.first().ifBlank {
            if (role.name == "MAIN") ensureMainWorkspace() else ""
        }
        check(workspaceId.isNotBlank()) { "لا توجد مساحة عمل سحابية مرتبطة بهذا الجهاز" }
        val installationId = preferences.getOrCreateInstallationId()
        val workspace = workspaceRef(workspaceId)
        val memberRef = workspace.collection("members").document(uid)

        if (role.name != "MAIN") {
            val member = memberRef.get().await()
            if (!member.exists()) {
                throw IllegalStateException("عضوية هذا الجهاز غير مسجلة في مساحة العمل السحابية. أعد ربط الجهاز باستخدام رمز دعوة جديد.")
            }
            val status = member.getString("status").orEmpty()
            if (status == "KICKED" || status == "REVOKED" || status == "UNLINKED") {
                repository.clearAllUserData(preserveAuditLogs = false)
                preferences.markSubDeviceKicked()
                throw IllegalStateException("تم إيقاف ارتباط هذا الجهاز من المستخدم الرئيسي")
            }
            check(status == "ACTIVE") { "حالة ارتباط هذا الجهاز غير نشطة في السحابة" }
            val permissions = permissionsFromMap(
                member.get("permissions") as? Map<*, *> ?: emptyMap<String, Any?>()
            )
            preferences.updateSubDevicePermissions(permissions)
        }

        markPresence(workspaceId, uid, installationId)
        refreshMainDevicePresence(workspaceId, role.name == "MAIN")

        val recordsRef = workspace.collection("records")
        val file = stateFile(workspaceId, installationId)
        val baseline = readState(file)
        // Discard old Firestore cursors for the catalog now owned by Supabase. This
        // prevents legacy "missing locally" records from being recreated as Firestore
        // tombstones, and keeps this transport out of category/unit synchronization.
        baseline.hashes.keys
            .filter { key -> supabaseManagedCatalogPrefixes.any { prefix -> key.startsWith(prefix) } }
            .forEach(baseline.hashes::remove)

        // Legacy installs without a cursor perform one bootstrap read. Every later
        // reconciliation fetches only records whose server timestamp changed.
        val recordsQuery = if (baseline.lastRecordsUpdatedAt > 0L) {
            recordsRef
                .whereGreaterThanOrEqualTo("updatedAt", Timestamp(Date(baseline.lastRecordsUpdatedAt)))
                .orderBy("updatedAt")
        } else {
            recordsRef
        }
        val remoteDocs = recordsQuery.get(com.google.firebase.firestore.Source.SERVER).await().documents
            .filterNot { doc ->
                doc.getString("entityType").orEmpty() in supabaseManagedCatalogTypes ||
                    supabaseManagedCatalogPrefixes.any { prefix -> doc.id.startsWith(prefix) }
            }
        val remoteById = remoteDocs.associate { doc ->
            doc.id to recordFromDocument(doc.id, doc.data ?: emptyMap())
        }.toMutableMap()
        val newestRecordTimestamp = remoteDocs.mapNotNull { it.getTimestamp("updatedAt")?.toDate()?.time }
            .maxOrNull()
        val localById = repository.exportAllEntitiesForCloud()
            .filterNot { it.entityType in supabaseManagedCatalogTypes }
            .associateBy { it.docId }
        // Fetch exact cloud documents only for locally removed entities so tombstones
        // retain their original entity type and local ID without a collection scan.
        val locallyRemovedIds = baseline.hashes.keys - localById.keys - remoteById.keys
        locallyRemovedIds.forEach { id ->
            val snapshot = recordsRef.document(id)
                .get(com.google.firebase.firestore.Source.SERVER).await()
            if (snapshot.exists()) {
                remoteById[id] = recordFromDocument(id, snapshot.data ?: emptyMap())
            }
        }
        val merged = linkedMapOf<String, CloudEntityRecord>()
        val writes = mutableListOf<CloudEntityRecord>()
        val conflictsToArchive = mutableListOf<Triple<CloudEntityRecord, CloudEntityRecord, String>>()
        val allIds = (baseline.hashes.keys + localById.keys + remoteById.keys).toSortedSet()

        for (id in allIds) {
            val local = localById[id]
            val remote = remoteById[id]
            val baseHash = baseline.hashes[id]
            val localHash = local?.let(::signature)
            val remoteHash = remote?.let(::signature)
            val localDeleted = local == null && baseHash != null
            val localChanged = local != null && (baseHash == null || localHash != baseHash)
            val remoteChanged = remote != null && remoteHash != baseHash

            val chosen = when {
                // A device restored from Google Drive may have lost its local sync baseline.
                // Prefer the already-shared cloud version for matching IDs; only local-only
                // records are uploaded on that first reconciliation.
                baseHash == null && remote != null -> {
                    if (local != null && localHash != remoteHash) {
                        conflictsToArchive.add(
                            Triple(localToRecord(local, workspaceId, uid), remote, "REMOTE_WINS:")
                        )
                    }
                    remote
                }
                localChanged && remoteChanged && localHash != remoteHash -> {
                    // A true conflict must never silently overwrite the shared cloud stock.
                    // Preserve the local operation in the conflict document and keep the
                    // already-committed shared version until an authorized resolution.
                    conflictsToArchive.add(
                        Triple(localToRecord(local!!, workspaceId, uid), remote!!, baseHash.orEmpty())
                    )
                    remote
                }
                localDeleted -> CloudEntityRecord(
                    id = id,
                    workspaceId = workspaceId,
                    entityType = remote?.entityType ?: "unknown",
                    localId = remote?.localId ?: 0L,
                    payload = emptyMap(),
                    updatedByUid = uid,
                    isDeleted = true
                )
                localChanged -> localToRecord(local!!, workspaceId, uid)
                remoteChanged -> remote
                local != null -> localToRecord(local, workspaceId, uid)
                else -> remote
            }

            if (chosen != null) {
                merged[id] = chosen
                val mustUpload = if (remote != null) {
                    signature(remote) != signature(chosen)
                } else {
                    // A missing remote document in a delta response means "unchanged"
                    // when a baseline exists, not "missing in Firestore".
                    baseHash == null || localChanged || localDeleted
                }
                if (mustUpload) writes.add(chosen)
            }
        }

        var archivedConflicts = 0
        val conflictsRef = workspace.collection("conflicts")
        conflictsToArchive.chunked(5).forEach { chunk ->
            val batch = firestore.batch()
            chunk.forEach { (localVersion, remoteVersion, baseHash) ->
                val localHash = signature(localVersion)
                val remoteHash = signature(remoteVersion)
                val remoteWon = baseHash.startsWith("REMOTE_WINS:")
                val originalBaseHash = if (remoteWon) baseHash.removePrefix("REMOTE_WINS:") else baseHash
                val conflictId = sha256(
                    "${localVersion.id}|${originalBaseHash}|${localHash}|${remoteHash}"
                )
                batch.set(
                    conflictsRef.document(conflictId),
                    mapOf(
                        "workspaceId" to workspaceId,
                        "recordId" to localVersion.id,
                        "entityType" to localVersion.entityType,
                        "localId" to localVersion.localId,
                        "baseHash" to originalBaseHash,
                        "localHash" to localHash,
                        "remoteHash" to remoteHash,
                        "localVersion" to mapOf(
                            "entityType" to localVersion.entityType,
                            "localId" to localVersion.localId,
                            "payload" to localVersion.payload,
                            "isDeleted" to localVersion.isDeleted,
                            "updatedByUid" to localVersion.updatedByUid
                        ),
                        "remoteVersion" to mapOf(
                            "entityType" to remoteVersion.entityType,
                            "localId" to remoteVersion.localId,
                            "payload" to remoteVersion.payload,
                            "isDeleted" to remoteVersion.isDeleted,
                            "updatedByUid" to remoteVersion.updatedByUid
                        ),
                        "resolution" to "PENDING",
                        "status" to "PENDING",
                        "createdByUid" to uid,
                        "operationCreatorUid" to localVersion.updatedByUid,
                        "createdByDeviceId" to installationId,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            archivedConflicts += chunk.size
        }

        var uploaded = 0
        // A sub-device write can consult its own member document and a voucher parent in Rules.
        // Keeping batches small stays comfortably inside Firestore's 20 document-access call limit.
        val orderedWrites = writes.sortedWith(
            compareBy<CloudEntityRecord> { if (it.entityType == "voucher") 0 else 1 }
                .thenBy { it.id }
        )
        orderedWrites.chunked(5).forEach { chunk ->
            val batch = firestore.batch()
            chunk.forEach { record ->
                batch.set(
                    recordsRef.document(record.id),
                    recordToMap(workspaceId, record, uid, installationId)
                )
            }
            batch.commit().await()
            uploaded += chunk.size
        }

        val mergedList = merged.values.toList()
        val needsLocalApply = mergedList.size != localById.size ||
            mergedList.any { rec -> localById[rec.id]?.let(::signature) != signature(rec) }
        if (needsLocalApply) {
            // Do not replace Room with a stale snapshot if the user changed anything
            // while this sync was downloading and merging the remote collection.
            val latestLocalById = repository.exportAllEntitiesForCloud().associateBy { it.docId }
            val changedDuringSync = (localById.keys + latestLocalById.keys).any { id ->
                localById[id]?.let(::signature) != latestLocalById[id]?.let(::signature)
            }
            check(!changedDuringSync) {
                "تم تعديل بيانات محلية أثناء المزامنة. احتفظ التطبيق بهذه التعديلات وسيعيد المحاولة تلقائياً."
            }
            val result = repository.replaceDatabaseFromCloudEntitiesSafely(mergedList)
            check(result.isSuccess) {
                result.exceptionOrNull()?.message ?: "تعذر تطبيق التغييرات السحابية على قاعدة البيانات المحلية"
            }
        }

        // Keep the per-record baseline for conflict detection, but advance the remote
        // cursor only after successful application and uploads. A one-millisecond
        // overlap is avoided by using an inclusive timestamp query and idempotent merge.
        val actualLocalAfterMerge = repository.exportAllEntitiesForCloud().associateBy { it.docId }
        mergedList.forEach { record ->
            baseline.hashes[record.id] = if (record.isDeleted) {
                signature(record)
            } else {
                actualLocalAfterMerge[record.id]?.let(::signature) ?: signature(record)
            }
        }
        if (newestRecordTimestamp != null) {
            baseline.lastRecordsUpdatedAt = maxOf(baseline.lastRecordsUpdatedAt, newestRecordTimestamp)
        }

        val auditCount = syncAuditLogs(workspaceId, baseline)
        writeState(file, baseline)
        CloudSyncResult(
            uploaded = uploaded,
            downloaded = mergedList.count { rec ->
                val local = localById[rec.id]
                rec.isDeleted || local?.let(::signature) != signature(rec)
            },
            auditLogs = auditCount,
            serverTimestamp = System.currentTimeMillis(),
            conflictsArchived = archivedConflicts
        )
    }

    private fun hasNetworkConnection(): Boolean {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private suspend fun markPresence(workspaceId: String, uid: String, installationId: String) {
        workspaceRef(workspaceId).collection("members").document(uid).set(
            mapOf(
                "uid" to uid,
                "installationId" to installationId,
                "online" to true,
                "lastSeenAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ),
            SetOptions.merge()
        ).await()
    }

    private suspend fun refreshMainDevicePresence(workspaceId: String, isMain: Boolean) {
        if (!isMain) return
        val members = workspaceRef(workspaceId).collection("members").get().await()
        val memberStateBySlot = members.documents.mapNotNull { doc ->
            val slotId = doc.getString("deviceSlotId") ?: return@mapNotNull null
            val timestamp = if (doc.getBoolean("online") == true) {
                doc.getTimestamp("lastSeenAt")?.toDate()?.time ?: 0L
            } else 0L
            val status = doc.getString("status").orEmpty()
            slotId to (timestamp to status)
        }.toMap()
        val current = preferences.getLinkedSubDevicesSnapshot()
        if (current.isNotEmpty()) {
            preferences.saveLinkedSubDevices(
                current.map { slot ->
                    val state = memberStateBySlot[slot.id]
                    if (state == null) {
                        slot
                    } else {
                        val (seen, status) = state
                        slot.copy(
                            isClaimed = status == "ACTIVE",
                            isKicked = status == "KICKED" || status == "REVOKED",
                            wasUnlinked = status == "UNLINKED" || slot.wasUnlinked,
                            lastSeenAt = seen
                        )
                    }
                }
            )
        }
    }

    private suspend fun syncAuditLogs(workspaceId: String, syncState: SyncState): Int {
        val workspace = workspaceRef(workspaceId)
        val auditRef = workspace.collection("auditLogs")
        val uid = requireUserUid()
        val installationId = preferences.getOrCreateInstallationId()
        val workspaceSnapshot = workspace.get().await()
        val ownerUid = workspaceSnapshot.getString("ownerUid").orEmpty()
        val ownerInstallationId = workspaceSnapshot.getString("mainInstallationId").orEmpty()
        // A secondary member is allowed to read only its own membership document.
        // Listing the whole members collection here caused PERMISSION_DENIED on every
        // sub-device sync, preventing its audit entries from reaching the shared log.
        val currentMemberSnapshot = workspace.collection("members").document(uid).get().await()
        val currentMember = currentMemberSnapshot.takeIf { it.exists() }
        data class AuditActor(
            val uid: String,
            val deviceSlotId: String,
            val installationId: String,
            val role: String
        )

        val actorByDeviceName = linkedMapOf(
            "الجهاز الرئيسي" to AuditActor(ownerUid, "", ownerInstallationId, "MAIN")
        )
        val currentDeviceName = currentMember?.getString("deviceName").orEmpty()
            .ifBlank { if (currentMember?.getString("role") == "MAIN" || uid == ownerUid) "الجهاز الرئيسي" else "" }
        if (currentDeviceName.isNotBlank()) {
            actorByDeviceName[currentDeviceName] = AuditActor(
                uid = uid,
                deviceSlotId = currentMember?.getString("deviceSlotId").orEmpty(),
                installationId = currentMember?.getString("installationId").orEmpty().ifBlank { installationId },
                role = currentMember?.getString("role").orEmpty().ifBlank { if (uid == ownerUid) "MAIN" else "SUB" }
            )
        }
        val currentActor = AuditActor(
            uid = uid,
            deviceSlotId = currentMember?.getString("deviceSlotId").orEmpty(),
            installationId = installationId,
            role = currentMember?.getString("role").orEmpty()
        )
        fun actorFor(deviceName: String): AuditActor? {
            val cleanName = deviceName.trim()
            return actorByDeviceName[cleanName]
                ?: if (cleanName.isBlank() || cleanName == currentDeviceName) currentActor else null
        }

        val localLogs = repository.operationAuditLogs.first()
        val localIds = localLogs.map(::auditDocumentId).toSet()
        // First sync after upgrading an older installation imports the historical log
        // once. Subsequent calls query only the timestamp window that may have changed.
        val remoteAuditQuery = if (syncState.lastAuditTimestamp > 0L) {
            auditRef
                .whereGreaterThanOrEqualTo("timestamp", syncState.lastAuditTimestamp)
                .orderBy("timestamp")
        } else {
            auditRef
        }
        val remoteSnapshot = remoteAuditQuery.get(com.google.firebase.firestore.Source.SERVER).await()
        val remoteIds = remoteSnapshot.documents.map { it.id }.toSet()
        syncState.uploadedAuditIds.addAll(remoteIds)
        val newLogs = localLogs.filter {
            val id = auditDocumentId(it)
            id !in syncState.uploadedAuditIds && id !in remoteIds
        }

        newLogs.chunked(450).forEach { chunk ->
            val batch = firestore.batch()
            chunk.forEach { log ->
                val docId = auditDocumentId(log)
                val actor = actorFor(log.deviceName)
                val data = mutableMapOf<String, Any>(
                    "workspaceId" to workspaceId,
                    "timestamp" to log.timestamp,
                    "actorName" to log.actorName,
                    "deviceName" to log.deviceName,
                    "operationType" to log.operationType,
                    "title" to log.title,
                    "details" to log.details,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                actor?.let {
                    data["actorUid"] = it.uid
                    data["deviceSlotId"] = it.deviceSlotId
                    data["installationId"] = it.installationId
                    data["actorRole"] = it.role
                }
                batch.set(auditRef.document(docId), data)
            }
            batch.commit().await()
            chunk.forEach { syncState.uploadedAuditIds.add(auditDocumentId(it)) }
        }

        // Older audit documents were stored without UID/slot metadata. Backfill
        // any whose deviceName still matches a known member, without replacing
        // their original timestamp or operation details.
        val legacyMetadata = remoteSnapshot.documents.mapNotNull { doc ->
            if (!doc.getString("actorUid").isNullOrBlank()) return@mapNotNull null
            val actor = actorFor(doc.getString("deviceName").orEmpty()) ?: return@mapNotNull null
            doc.reference to actor
        }
        legacyMetadata.chunked(450).forEach { chunk ->
            val batch = firestore.batch()
            chunk.forEach { (reference, actor) ->
                batch.set(
                    reference,
                    mapOf(
                        "actorUid" to actor.uid,
                        "deviceSlotId" to actor.deviceSlotId,
                        "installationId" to actor.installationId,
                        "actorRole" to actor.role
                    ),
                    SetOptions.merge()
                )
            }
            batch.commit().await()
        }

        val newestAuditTimestamp = remoteSnapshot.documents.mapNotNull {
            (it.get("timestamp") as? Number)?.toLong()
        }.maxOrNull()
        if (newestAuditTimestamp != null) {
            syncState.lastAuditTimestamp = maxOf(syncState.lastAuditTimestamp, newestAuditTimestamp)
        }

        val incoming = remoteSnapshot.documents.mapNotNull { doc ->
            if (doc.id in localIds) return@mapNotNull null
            val data = doc.data ?: return@mapNotNull null
            val timestamp = (data["timestamp"] as? Number)?.toLong() ?: return@mapNotNull null
            OperationAuditLog(
                timestamp = timestamp,
                actorName = data["actorName"] as? String ?: "",
                deviceName = data["deviceName"] as? String ?: "",
                operationType = data["operationType"] as? String ?: "GENERAL",
                title = data["title"] as? String ?: "",
                details = data["details"] as? String ?: ""
            )
        }
        if (incoming.isNotEmpty()) repository.importOperationLogsFromMain(incoming)
        return incoming.size + newLogs.size
    }

    private fun auditDocumentId(log: OperationAuditLog): String =
        sha256(
            listOf(
                log.timestamp, log.actorName, log.deviceName, log.operationType, log.title, log.details
            ).joinToString("|")
        )

    private fun permissionsMap(p: DevicePermissions): Map<String, Any?> = mapOf(
        "isMainDevice" to p.isMainDevice,
        "canAddItems" to p.canAddItems,
        "canInward" to p.canInward,
        "canDisburse" to p.canDisburse,
        "canEditDelete" to p.canEditDelete,
        "canEditInventory" to p.canEditInventory,
        "canDeleteItem" to p.canDeleteItem,
        "canEditIssueVoucher" to p.canEditIssueVoucher,
        "canDeleteIssueVoucher" to p.canDeleteIssueVoucher,
        "canEditSupplyVoucher" to p.canEditSupplyVoucher,
        "canDeleteSupplyVoucher" to p.canDeleteSupplyVoucher,
        "canEditCatalogItems" to p.canEditCatalogItems,
        "canManageUnitsAndCategories" to p.canManageUnitsAndCategories,
        "isKicked" to p.isKicked,
        "canBackup" to p.canBackup,
        "canViewAllWarehouses" to p.canViewAllWarehouses,
        "warehousePermissions" to p.warehousePermissions.map { w ->
            mapOf(
                "warehouseId" to w.warehouseId,
                "canView" to w.canView,
                "canInward" to w.canInward,
                "canDisburse" to w.canDisburse,
                "canTransfer" to false,
                "canExcludeSerialUnits" to w.canExcludeSerialUnits,
                 "canRestoreExcludedItems" to w.canRestoreExcludedItems,
                 "canDeleteExcludedItems" to w.canDeleteExcludedItems,
                 "canRestoreDeletedItems" to w.canRestoreDeletedItems,
                 "canDeleteDeletedItems" to w.canDeleteDeletedItems,
                 "canRestoreDeletedExcludedItems" to w.canRestoreDeletedExcludedItems,
                 "canDeleteDeletedExcludedItems" to w.canDeleteDeletedExcludedItems,
                "canAdjust" to w.canAdjust,
                "canReports" to w.canReports,
                "canEdit" to w.canEdit,
                "canEditInventory" to w.canEditInventory,
                "canDeleteItem" to w.canDeleteItem,
                 "canAddItem" to w.canAddItem,
                 "canDeleteWarehouse" to w.canDeleteWarehouse,
                 "canAddPersonnel" to w.canAddPersonnel,
                 "canEditPersonnelArming" to w.canEditPersonnelArming,
                 "canCorrectPersonnelExcel" to w.canCorrectPersonnelExcel,
                 "canCorrectPersonnelArmingExcel" to w.canCorrectPersonnelArmingExcel,
                 "canSavePersonnelReports" to w.canSavePersonnelReports,
                 "canSavePersonnelArmingReports" to w.canSavePersonnelArmingReports,
                "canEditIssueVoucher" to w.canEditIssueVoucher,
                "canDeleteIssueVoucher" to w.canDeleteIssueVoucher,
                "canEditSupplyVoucher" to w.canEditSupplyVoucher,
                "canDeleteSupplyVoucher" to w.canDeleteSupplyVoucher,
                "canAddItem" to w.canAddItem,
                "canDeleteWarehouse" to w.canDeleteWarehouse,
                "showPersonnelStatusInCards" to w.showPersonnelStatusInCards,
                "showPersonnelNotesInCards" to w.showPersonnelNotesInCards,
                "showPersonnelStatusInReports" to w.showPersonnelStatusInReports,
                "showPersonnelNotesInReports" to w.showPersonnelNotesInReports,
                 "showPersonnelArmedStatusInCards" to w.showPersonnelArmedStatusInCards,
                 "showPersonnelWeaponNumberInCards" to w.showPersonnelWeaponNumberInCards,
                 "showPersonnelWeaponNoteInCards" to w.showPersonnelWeaponNoteInCards,
                 "showPersonnelArmedStatusInEditor" to w.showPersonnelArmedStatusInEditor,
                 "showPersonnelWeaponNumberInEditor" to w.showPersonnelWeaponNumberInEditor,
                 "showPersonnelWeaponNoteInEditor" to w.showPersonnelWeaponNoteInEditor,
                 "showPersonnelArmedStatusInReports" to w.showPersonnelArmedStatusInReports,
                 "showPersonnelWeaponNumberInReports" to w.showPersonnelWeaponNumberInReports,
                 "showPersonnelWeaponNoteInReports" to w.showPersonnelWeaponNoteInReports,
                 "showPersonnelOutsideRateOnDashboard" to w.showPersonnelOutsideRateOnDashboard,
                 "showPersonnelHomeOnlyToggle" to w.showPersonnelHomeOnlyToggle,
                "canViewPrivateReportTemplates" to w.canViewPrivateReportTemplates,
                "canViewPersonnelDetailedModel" to w.canViewPersonnelDetailedModel,
                 "canTransferMainOwnership" to w.canTransferMainOwnership,
                "restrictItemCategories" to w.restrictItemCategories,
                "visibleItemCategories" to w.visibleItemCategories,
                "restrictPersonnelMainUnits" to w.restrictPersonnelMainUnits,
                "visiblePersonnelMainUnits" to w.visiblePersonnelMainUnits
            )
        },
        "canInwardWarehouseIds" to p.warehousePermissions.filter { it.canView && it.canInward }.map { it.warehouseId },
        "canDisburseWarehouseIds" to p.warehousePermissions.filter { it.canView && it.canDisburse }.map { it.warehouseId },
        "canTransferWarehouseIds" to emptyList<Long>(),
        "canExcludeSerialUnitsWarehouseIds" to p.warehousePermissions.filter { it.canView && it.canExcludeSerialUnits }.map { it.warehouseId },
        "canAdjustWarehouseIds" to p.warehousePermissions.filter { it.canView && it.canAdjust }.map { it.warehouseId },
        "canEditWarehouseIds" to p.warehousePermissions.filter { it.canView && it.canEdit }.map { it.warehouseId },
        "canEditInventoryWarehouseIds" to p.warehousePermissions.filter { it.canView && it.canEditInventory }.map { it.warehouseId },
        "canDeleteItemWarehouseIds" to p.warehousePermissions.filter { it.canView && it.canDeleteItem }.map { it.warehouseId },
        "canAddItemWarehouseIds" to p.warehousePermissions.filter { it.canView && it.canAddItem }.map { it.warehouseId },
        "canDeleteWarehouseIds" to p.warehousePermissions.filter { it.canView && it.canDeleteWarehouse }.map { it.warehouseId }
    )

    private fun permissionsFromMap(raw: Map<*, *>): DevicePermissions {
        fun bool(key: String, default: Boolean = false) = raw[key] as? Boolean ?: default
        val grants = (raw["warehousePermissions"] as? List<*>)?.mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            fun g(key: String, default: Boolean = false) = m[key] as? Boolean ?: default
            WarehousePermission(
                warehouseId = (m["warehouseId"] as? Number)?.toLong() ?: 0L,
                canView = g("canView", true),
                canInward = g("canInward"),
                canDisburse = g("canDisburse"),
                canTransfer = false,
                canExcludeSerialUnits = g("canExcludeSerialUnits"),
                 canRestoreExcludedItems = g("canRestoreExcludedItems"),
                 canDeleteExcludedItems = g("canDeleteExcludedItems"),
                 canRestoreDeletedItems = g("canRestoreDeletedItems"),
                 canDeleteDeletedItems = g("canDeleteDeletedItems"),
                 canRestoreDeletedExcludedItems = g("canRestoreDeletedExcludedItems"),
                 canDeleteDeletedExcludedItems = g("canDeleteDeletedExcludedItems"),
                canAdjust = g("canAdjust"),
                canReports = g("canReports"),
                canEdit = g("canEdit"),
                canEditInventory = g("canEditInventory", g("canEdit")),
                canDeleteItem = g("canDeleteItem", g("canEdit")),
                 canAddItem = g("canAddItem"),
                 canDeleteWarehouse = g("canDeleteWarehouse"),
                 canAddPersonnel = g("canAddPersonnel"),
                 canEditPersonnelArming = g("canEditPersonnelArming"),
                 canCorrectPersonnelExcel = g("canCorrectPersonnelExcel"),
                 canCorrectPersonnelArmingExcel = g("canCorrectPersonnelArmingExcel"),
                 canSavePersonnelReports = g("canSavePersonnelReports"),
                 canSavePersonnelArmingReports = g("canSavePersonnelArmingReports"),
                canEditIssueVoucher = g("canEditIssueVoucher"),
                canDeleteIssueVoucher = g("canDeleteIssueVoucher"),
                canEditSupplyVoucher = g("canEditSupplyVoucher"),
                canDeleteSupplyVoucher = g("canDeleteSupplyVoucher"),
                canAddItem = g("canAddItem"),
                canDeleteWarehouse = g("canDeleteWarehouse"),
                showPersonnelStatusInCards = g("showPersonnelStatusInCards", true),
                showPersonnelNotesInCards = g("showPersonnelNotesInCards", true),
                showPersonnelStatusInReports = g("showPersonnelStatusInReports", true),
                showPersonnelNotesInReports = g("showPersonnelNotesInReports", true),
                 showPersonnelArmedStatusInCards = g("showPersonnelArmedStatusInCards", true),
                 showPersonnelWeaponNumberInCards = g("showPersonnelWeaponNumberInCards", true),
                 showPersonnelWeaponNoteInCards = g("showPersonnelWeaponNoteInCards", true),
                 showPersonnelArmedStatusInEditor = g("showPersonnelArmedStatusInEditor", true),
                 showPersonnelWeaponNumberInEditor = g("showPersonnelWeaponNumberInEditor", true),
                 showPersonnelWeaponNoteInEditor = g("showPersonnelWeaponNoteInEditor", true),
                 showPersonnelArmedStatusInReports = g("showPersonnelArmedStatusInReports", true),
                 showPersonnelWeaponNumberInReports = g("showPersonnelWeaponNumberInReports", true),
                 showPersonnelWeaponNoteInReports = g("showPersonnelWeaponNoteInReports", true),
                 showPersonnelOutsideRateOnDashboard = g("showPersonnelOutsideRateOnDashboard", true),
                 showPersonnelHomeOnlyToggle = g("showPersonnelHomeOnlyToggle", true),
                canViewPrivateReportTemplates = g("canViewPrivateReportTemplates"),
                canViewPersonnelDetailedModel = g("canViewPersonnelDetailedModel"),
                 canTransferMainOwnership = g("canTransferMainOwnership"),
                restrictItemCategories = g("restrictItemCategories"),
                visibleItemCategories = (m["visibleItemCategories"] as? List<*>)?.mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }.orEmpty(),
                restrictPersonnelMainUnits = g("restrictPersonnelMainUnits"),
                visiblePersonnelMainUnits = (m["visiblePersonnelMainUnits"] as? List<*>)?.mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }.orEmpty()
            )
        } ?: emptyList()
        return DevicePermissions(
            isMainDevice = false,
            canAddItems = bool("canAddItems"),
            canInward = bool("canInward"),
            canDisburse = bool("canDisburse"),
            canEditDelete = bool("canEditDelete"),
            canEditInventory = bool("canEditInventory"),
            canDeleteItem = bool("canDeleteItem"),
            canEditIssueVoucher = bool("canEditIssueVoucher"),
            canDeleteIssueVoucher = bool("canDeleteIssueVoucher"),
            canEditSupplyVoucher = bool("canEditSupplyVoucher"),
            canDeleteSupplyVoucher = bool("canDeleteSupplyVoucher"),
            canEditCatalogItems = bool("canEditCatalogItems"),
            canManageUnitsAndCategories = bool("canManageUnitsAndCategories", bool("canEditDelete")),
            isKicked = bool("isKicked"),
            canBackup = bool("canBackup"),
            canViewAllWarehouses = bool("canViewAllWarehouses"),
            warehousePermissions = grants
        )
    }
}
