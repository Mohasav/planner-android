package com.mohasav.planner

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.GET
import retrofit2.http.DELETE
import retrofit2.http.Header
import retrofit2.http.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal const val TASKLY_API_URL = "https://taskly-api-a89c.onrender.com/"
private const val TASKLY_OPENAPI_URL = "https://taskly-api-a89c.onrender.com/v1/integrations/chatgpt/openapi.json"

internal data class AuthRequest(
    val email: String,
    val password: String
)

internal data class AuthUser(
    val id: String,
    val email: String
)


internal data class IntegrationKeyRequest(val name: String, val scopes: List<String>)
internal data class IntegrationKeyCreated(
    val id: String,
    val name: String,
    @com.google.gson.annotations.SerializedName("api_key") val apiKey: String,
    val prefix: String,
    val scopes: List<String>
)
internal data class IntegrationKeyInfo(
    val id: String,
    val name: String,
    val prefix: String,
    val scopes: List<String>,
    @com.google.gson.annotations.SerializedName("created_at") val createdAt: Long,
    @com.google.gson.annotations.SerializedName("last_used_at") val lastUsedAt: Long?,
    @com.google.gson.annotations.SerializedName("revoked_at") val revokedAt: Long?
)

internal data class AuthResponse(
    val access_token: String,
    val token_type: String,
    val expires_in: Long,
    val user: AuthUser
)

internal interface TasklyAuthApi {
    @POST("v1/auth/login")
    suspend fun login(@Body request: AuthRequest): Response<AuthResponse>

    @POST("v1/auth/register")
    suspend fun register(@Body request: AuthRequest): Response<AuthResponse>

    @POST("v1/auth/logout")
    suspend fun logout(@Header("Authorization") authorization: String): Response<Map<String, Any>>

    @POST("v1/integrations/chatgpt/keys")
    suspend fun createIntegrationKey(
        @Header("Authorization") authorization: String,
        @Body request: IntegrationKeyRequest
    ): Response<IntegrationKeyCreated>

    @GET("v1/integrations/chatgpt/keys")
    suspend fun listIntegrationKeys(
        @Header("Authorization") authorization: String
    ): Response<List<IntegrationKeyInfo>>

    @DELETE("v1/integrations/chatgpt/keys/{keyId}")
    suspend fun revokeIntegrationKey(
        @Header("Authorization") authorization: String,
        @Path("keyId") keyId: String
    ): Response<Map<String, Any>>
}

internal object SecureTokenStore {
    private const val ALIAS = "taskly_secure_session"
    private const val PREFS = "taskly_secure_storage"
    private const val TOKEN = "access_token"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(ALIAS, null)
        if (existing != null) return existing as SecretKey

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    fun save(context: Context, token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val combined = cipher.iv + encrypted

        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(TOKEN, Base64.encodeToString(combined, Base64.NO_WRAP))
            .apply()
    }

    fun read(context: Context): String? {
        return try {
            val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(TOKEN, null) ?: return null

            val combined = Base64.decode(stored, Base64.NO_WRAP)
            val iv = combined.copyOfRange(0, 12)
            val encrypted = combined.copyOfRange(12, combined.size)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (_: Exception) {
            clear(context)
            null
        }
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(TOKEN).apply()
    }
}

internal object TasklyAuthClient {
    val api: TasklyAuthApi by lazy {
        Retrofit.Builder()
            .baseUrl(TASKLY_API_URL)
            .client(OkHttpClient.Builder().build())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(TasklyAuthApi::class.java)
    }
}

@Composable
fun TasklyAuthGate(
    content: @Composable (onLogout: () -> Unit) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var token by remember {
        mutableStateOf(SecureTokenStore.read(context))
    }

    if (token != null) {
        content {
            SecureTokenStore.clear(context)
            token = null
        }
    } else {
        TasklyLoginScreen(
            onAuthenticated = { newToken ->
                SecureTokenStore.save(context, newToken)
                token = newToken
            }
        )
    }
}

@Composable
private fun TasklyLoginScreen(
    onAuthenticated: (String) -> Unit
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var registering by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    val scope = rememberCoroutineScope()
    val background = Color(0xFF101C22)
    val card = Color(0xFF1B2B33)
    val mint = Color(0xFF42CDB5)
    val grey = Color(0xFF91A5A8)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(background)
            .padding(horizontal = 25.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Outlined.Sync,
            contentDescription = null,
            tint = mint,
            modifier = Modifier.size(48.dp)
        )

        Spacer(Modifier.height(15.dp))

        Text(
            "TASKLY",
            color = mint,
            fontSize = 27.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 4.sp
        )

        Text(
            "Your day. Your way.",
            color = grey,
            fontSize = 13.sp
        )

        Spacer(Modifier.height(35.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = card)
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    if (registering) "Create your account" else "Welcome back",
                    color = Color.White,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    if (registering)
                        "Create an account to access your tasks across devices."
                    else
                        "Sign in to access your Taskly account.",
                    color = grey,
                    fontSize = 12.sp
                )

                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Email address") },
                    leadingIcon = { Icon(Icons.Outlined.Mail, null) }
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Password") },
                    leadingIcon = { Icon(Icons.Outlined.Lock, null) },
                    visualTransformation = PasswordVisualTransformation()
                )

                if (message.isNotBlank()) {
                    Text(message, color = Color(0xFFFF9B9B), fontSize = 12.sp)
                }

                Button(
                    onClick = {
                        message = ""
                        loading = true

                        scope.launch {
                            try {
                                val response = withContext(Dispatchers.IO) {
                                    val request = AuthRequest(
                                        email.trim().lowercase(),
                                        password
                                    )
                                    if (registering) {
                                        TasklyAuthClient.api.register(request)
                                    } else {
                                        TasklyAuthClient.api.login(request)
                                    }
                                }

                                if (response.isSuccessful) {
                                    val result = response.body()
                                    if (result?.access_token.isNullOrBlank()) {
                                        message = "The server returned an invalid session."
                                    } else {
                                        onAuthenticated(result!!.access_token)
                                    }
                                } else {
                                    val error = response.errorBody()?.string()
                                    message = try {
                                        JsonParser.parseString(error)
                                            .asJsonObject.get("detail").asString
                                    } catch (_: Exception) {
                                        "Authentication failed. Please try again."
                                    }
                                }
                            } catch (e: Exception) {
                                message = e.message
                                    ?: "Unable to connect. Check your internet connection."
                            } finally {
                                loading = false
                            }
                        }
                    },
                    enabled = !loading &&
                        email.contains("@") &&
                        password.isNotBlank() &&
                        (!registering || password.length >= 12),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(15.dp)
                ) {
                    if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(21.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(
                            if (registering) "Create account" else "Sign in",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                TextButton(
                    onClick = {
                        registering = !registering
                        message = ""
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        if (registering)
                            "Already have an account? Sign in"
                        else
                            "New to Taskly? Create an account",
                        color = mint,
                        fontSize = 12.sp
                    )
                }

                if (registering) {
                    Text(
                        "Password must contain at least 12 characters.",
                        color = grey,
                        fontSize = 10.sp
                    )
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        Text(
            "Your existing local tasks remain on this device.",
            color = grey,
            fontSize = 11.sp
        )
    }
}



@Composable
private fun TasklyChatGPTKeyManager(token: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var keys by remember(token) { mutableStateOf<List<IntegrationKeyInfo>>(emptyList()) }
    var oneTimeKey by remember(token) { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val authHeader = "Bearer $token"

    LaunchedEffect(token) {
        try {
            val response = withContext(Dispatchers.IO) { TasklyAuthClient.api.listIntegrationKeys(authHeader) }
            if (response.isSuccessful) keys = response.body().orEmpty()
        } catch (_: Exception) { message = "Could not load ChatGPT connection keys." }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF243943))
    ) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("ChatGPT connection", color = Color.White, fontWeight = FontWeight.Bold)
            Text("Create a private key for a ChatGPT Action. The key is shown only once.", color = Color(0xFF91A5A8), fontSize = 11.sp)
            Text("Action schema", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text(TASKLY_OPENAPI_URL, color = Color(0xFF8BE0CE), fontSize = 10.sp)
            OutlinedButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Taskly OpenAPI schema", TASKLY_OPENAPI_URL))
                message = "OpenAPI URL copied. Paste it into your ChatGPT Action schema field."
            }, modifier = Modifier.fillMaxWidth()) { Text("Copy Action schema URL") }
            if (oneTimeKey != null) {
                Text("Copy this key now. It cannot be shown again.", color = Color(0xFF8BE0CE), fontSize = 11.sp)
                Text(oneTimeKey!!, color = Color.White, fontSize = 10.sp)
                OutlinedButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Taskly ChatGPT API key", oneTimeKey))
                    message = "API key copied. Store it somewhere private."
                }, modifier = Modifier.fillMaxWidth()) { Text("Copy API key") }
            }
            Button(
                onClick = {
                    loading = true
                    message = ""
                    scope.launch {
                        try {
                            val response = withContext(Dispatchers.IO) {
                                TasklyAuthClient.api.createIntegrationKey(
                                    authHeader,
                                    IntegrationKeyRequest("ChatGPT", listOf("read", "write"))
                                )
                            }
                            if (response.isSuccessful) {
                                oneTimeKey = response.body()?.apiKey
                                val refreshed = withContext(Dispatchers.IO) { TasklyAuthClient.api.listIntegrationKeys(authHeader) }
                                if (refreshed.isSuccessful) keys = refreshed.body().orEmpty()
                                message = "Connection key created with read and write access."
                            } else message = "Could not create the connection key."
                        } catch (_: Exception) { message = "Could not reach the Taskly server." }
                        finally { loading = false }
                    }
                },
                enabled = !loading,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                if (loading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text("Create ChatGPT API key")
            }
            keys.filter { it.revokedAt == null }.forEach { key ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(key.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text("${key.prefix}… · ${key.scopes.joinToString()}", color = Color(0xFF91A5A8), fontSize = 10.sp)
                    }
                    TextButton(onClick = {
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) { TasklyAuthClient.api.revokeIntegrationKey(authHeader, key.id) }
                                if (result.isSuccessful) keys = keys.map { if (it.id == key.id) it.copy(revokedAt = System.currentTimeMillis()) else it }
                            } catch (_: Exception) { message = "Could not revoke this key." }
                        }
                    }) { Text("Revoke", color = Color(0xFFFFA3A3), fontSize = 11.sp) }
                }
            }
            if (message.isNotBlank()) Text(message, color = Color(0xFF8BE0CE), fontSize = 10.sp)
        }
    }
}

@Composable
fun TasklyAccountSection() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var token by remember { mutableStateOf(SecureTokenStore.read(context)) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var registering by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(token) {
        if (token != null) TasklySyncScheduler.schedulePeriodic(context)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1B2B33))
    ) {
        Column(
            modifier = Modifier.padding(17.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.CloudDone, null, tint = Color(0xFF42CDB5))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Cloud & account", color = Color(0xFFF1F7F6), fontWeight = FontWeight.Bold)
                    Text("Offline-first. Sync when you're connected.", color = Color(0xFF91A5A8), fontSize = 11.sp)
                }
            }
            if (token != null) {
                Text("Your Taskly account is connected on this device.", color = Color(0xFF8BE0CE), fontSize = 12.sp)
                Button(
                    onClick = {
                        TasklySyncScheduler.enqueueNow(context)
                        message = "Sync queued. It will run when the network is available."
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(13.dp)
                ) {
                    Icon(Icons.Outlined.CloudUpload, null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("Sync now")
                }
                OutlinedButton(
                    onClick = {
                        val currentToken = token
                        scope.launch {
                            try {
                                if (currentToken != null) withContext(Dispatchers.IO) {
                                    TasklyAuthClient.api.logout("Bearer $currentToken")
                                }
                            } catch (_: Exception) { /* Local sign-out must still work offline. */ }
                            SecureTokenStore.clear(context)
                            TasklySyncScheduler.cancel(context)
                            token = null
                            message = "Signed out. Your local data is still available."
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(13.dp)
                ) {
                    Icon(Icons.Outlined.Logout, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("Sign out")
                }
            } else {
                Text(
                    if (registering) "Create an account to sync across devices." else "Sign in to sync your tasks and goals.",
                    color = Color(0xFF91A5A8), fontSize = 12.sp
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Email address") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedContainerColor = Color(0xFF243943), unfocusedContainerColor = Color(0xFF243943),
                        focusedBorderColor = Color(0xFF42CDB5), unfocusedBorderColor = Color(0xFF34515A)
                    )
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedContainerColor = Color(0xFF243943), unfocusedContainerColor = Color(0xFF243943),
                        focusedBorderColor = Color(0xFF42CDB5), unfocusedBorderColor = Color(0xFF34515A)
                    )
                )
                if (registering) Text("Use at least 12 characters.", color = Color(0xFF91A5A8), fontSize = 10.sp)
                Button(
                    onClick = {
                        loading = true
                        message = ""
                        scope.launch {
                            try {
                                val request = AuthRequest(email.trim().lowercase(), password)
                                val response = withContext(Dispatchers.IO) {
                                    if (registering) TasklyAuthClient.api.register(request)
                                    else TasklyAuthClient.api.login(request)
                                }
                                if (response.isSuccessful && !response.body()?.access_token.isNullOrBlank()) {
                                    val newToken = response.body()!!.access_token
                                    SecureTokenStore.save(context, newToken)
                                    token = newToken
                                    TasklySyncScheduler.schedulePeriodic(context)
                                    TasklySyncScheduler.enqueueNow(context)
                                    message = "Account connected. Your first sync has been queued."
                                    password = ""
                                } else {
                                    message = try {
                                        JsonParser.parseString(response.errorBody()?.string())
                                            .asJsonObject.get("detail").asString
                                    } catch (_: Exception) { "Unable to authenticate. Check your details." }
                                }
                            } catch (e: Exception) {
                                message = e.message ?: "Unable to connect. Your local data is safe."
                            } finally { loading = false }
                        }
                    },
                    enabled = !loading && email.contains("@") && password.isNotBlank() && (!registering || password.length >= 12),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(13.dp)
                ) {
                    if (loading) CircularProgressIndicator(modifier = Modifier.size(19.dp), strokeWidth = 2.dp)
                    else Text(if (registering) "Create account & sync" else "Sign in & sync")
                }
                TextButton(onClick = { registering = !registering; message = "" }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(if (registering) "Already have an account? Sign in" else "New to Taskly? Create an account", color = Color(0xFF8BE0CE), fontSize = 12.sp)
                }
            }
            if (message.isNotBlank()) Text(message, color = Color(0xFF8BE0CE), fontSize = 11.sp)
            Text("Your existing local tasks remain available without signing in.", color = Color(0xFF91A5A8), fontSize = 10.sp)
            if (token != null) TasklyChatGPTKeyManager(token!!)
        }
    }
}
