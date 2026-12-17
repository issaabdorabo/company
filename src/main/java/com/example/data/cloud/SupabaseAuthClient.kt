package com.example.data.cloud

import com.example.BuildConfig
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.IDToken
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage
import kotlin.time.Duration.Companion.seconds

/**
 * Supabase authentication session for cloud collaboration.
 *
 * Google Credential Manager supplies the Google ID token. Supabase validates that token
 * and issues its own access/refresh session used by Postgres RLS and Realtime.
 * Firebase Auth is retained temporarily for existing app integrations and Google Drive.
 */
object SupabaseAuthClient {
    val client by lazy {
        createSupabaseClient(
            supabaseUrl = BuildConfig.SUPABASE_URL,
            supabaseKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
        ) {
            requestTimeout = 30.seconds
            install(Auth)
            install(Postgrest)
            install(Realtime)
            install(Storage)
        }
    }

    suspend fun signInWithGoogleIdToken(idToken: String, rawNonce: String) {
        require(idToken.isNotBlank()) { "رمز Google غير موجود" }
        require(rawNonce.isNotBlank()) { "قيمة التحقق من Google غير موجودة" }
        client.auth.signInWith(IDToken) {
            this.idToken = idToken
            provider = Google
            nonce = rawNonce
        }
    }

    suspend fun signOut() {
        client.auth.signOut()
    }

    suspend fun awaitInitialization() { client.auth.awaitInitialization() }

    fun currentUserIdOrNull(): String? = client.auth.currentSessionOrNull()?.user?.id

    fun currentUserEmailOrNull(): String? = client.auth.currentSessionOrNull()?.user?.email
}
