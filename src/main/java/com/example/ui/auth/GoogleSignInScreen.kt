package com.example.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import android.os.Build
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.FirebaseUser
import com.example.data.cloud.SupabaseAuthClient
import com.example.util.AppDiagnostics
import com.example.data.cloud.SupabaseOperationRepository
import com.example.data.cloud.DeviceRole
import com.example.data.preferences.UserPreferencesManager
import kotlinx.coroutines.flow.first
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** Shows the failing authentication stage and safe underlying provider details. */
private fun buildDetailedSignInError(stage: String, error: Throwable): String {
    val causes = generateSequence(error) { it.cause }.take(5).mapNotNull { cause ->
        val message = cause.message?.trim()?.takeIf { it.isNotBlank() }
        val type = cause::class.simpleName ?: "Exception"
        if (message == null) type else "$type: $message"
    }.distinct().toList()
    val details = causes.joinToString(" ← ")
        .replace(Regex("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]+"), "Bearer [محجوب]")
        .replace(Regex("\\beyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\b"), "[رمز دخول محجوب]")
        .replace(Regex("(?i)(access_token|refresh_token|id_token|client_secret)=?[^\\s&,]+"), "\$1=[محجوب]")
        .take(700).ifBlank { "لم تُرجع الخدمة تفاصيل إضافية." }
    return "فشل تسجيل الدخول في المرحلة: $stage.\nالتفاصيل: $details"
}
@Composable
fun GoogleSignInScreen(onSignedIn: (FirebaseUser) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    var loading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.AccountCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.height(76.dp)
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = "مخزني الذكي",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "سجّل الدخول باستخدام حساب Google للمتابعة",
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(28.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                    Button(
                        onClick = {
                            if (loading) return@Button
                            scope.launch {
                                loading = true
                                errorMessage = null
                                var failedStage = "الاتصال بخدمة Google واختيار الحساب"
                                try {
                                    val rawNonce = UUID.randomUUID().toString()
                                    val hashedNonce = MessageDigest.getInstance("SHA-256")
                                        .digest(rawNonce.toByteArray())
                                        .joinToString("") { "%02x".format(it) }
                                    val googleIdOption = GetGoogleIdOption.Builder()
                                        .setFilterByAuthorizedAccounts(false)
                                        .setServerClientId(context.getString(com.example.R.string.default_web_client_id))
                                        .setNonce(hashedNonce)
                                        .setAutoSelectEnabled(false)
                                        .build()
                                    val request = GetCredentialRequest.Builder()
                                        .addCredentialOption(googleIdOption)
                                        .build()
                                    val result = credentialManager.getCredential(context, request)
                                    val googleIdCredential = when (val credential = result.credential) {
                                        is CustomCredential -> {
                                            if (credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                                                throw IllegalStateException("نوع حساب Google غير مدعوم.")
                                            }
                                            GoogleIdTokenCredential.createFrom(credential.data)
                                        }
                                        else -> throw IllegalStateException("لم يتم اختيار حساب Google صالح.")
                                    }
                                    // Supabase owns cloud collaboration auth; Firebase remains for legacy app/Drive integration.
                                    failedStage = "التحقق من حساب Google وإنشاء جلسة Supabase"
                                    SupabaseAuthClient.signInWithGoogleIdToken(googleIdCredential.idToken, rawNonce)

                                    // The first account creates the owner workspace. If this is a
                                    // secondary account, create_workspace rejects it while the
                                    // user can continue to the QR invitation flow.
                                    runCatching {
                                        val preferences = UserPreferencesManager(context)
                                        if (preferences.deviceRoleFlow.first() == DeviceRole.MAIN) {
                                            SupabaseOperationRepository().ensureMainDeviceIdentity(
                                                preferences = preferences,
                                                workspaceName = preferences.orgNameFlow.first(),
                                                deviceName = listOf(Build.MANUFACTURER, Build.MODEL)
                                                    .filter { it.isNotBlank() }
                                                    .joinToString(" ")
                                                    .ifBlank { "Android Main Device" }
                                            )
                                        }
                                    }.onFailure { identityError ->
                                        Log.w("GoogleSignIn", "Supabase workspace identity not created yet", identityError)
                                    }

                                    failedStage = "تسجيل الحساب في Firebase (خدمات التطبيق والنسخ الاحتياطي)"
                                    val firebaseCredential = GoogleAuthProvider.getCredential(googleIdCredential.idToken, null)
                                    val authResult = FirebaseAuth.getInstance().signInWithCredential(firebaseCredential).await()
                                    val user = authResult.user ?: throw IllegalStateException("أعاد Firebase نتيجة تسجيل دخول دون مستخدم.")
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                            AppDiagnostics.flushPending(
                                                context = context,
                                                cloud = SupabaseOperationRepository(),
                                                preferences = UserPreferencesManager(context)
                                            )
                                        }
                                    }
                                    failedStage = "تهيئة التطبيق بعد تسجيل الدخول"
                                    onSignedIn(user)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    AppDiagnostics.queueEvent(
                                        context = context,
                                        eventType = "AUTH_SESSION_FAILURE",
                                        severity = "WARNING",
                                        summary = "$failedStage: ${e.javaClass.simpleName}"
                                    )
                                    errorMessage = buildDetailedSignInError(failedStage, e)
                                } finally {
                                    loading = false
                                }
                            }
                        },
                        enabled = !loading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (loading) {
                            CircularProgressIndicator(
                                modifier = Modifier.height(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Text("المتابعة باستخدام Google")
                        }
                    }
                    if (errorMessage != null) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = errorMessage.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
    }
}
