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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val API_URL = "https://taskly-api-a89c.onrender.com/"

private data class AuthRequest(
    val email: String,
    val password: String
)

private data class AuthUser(
    val id: Long,
    val email: String
)

private data class AuthResponse(
    val access_token: String,
    val token_type: String,
    val expires_in: Long,
    val user: AuthUser
)

private interface TasklyAuthApi {
    @POST("v1/auth/login")
    suspend fun login(@Body request: AuthRequest): Response<AuthResponse>

    @POST("v1/auth/register")
    suspend fun register(@Body request: AuthRequest): Response<AuthResponse>
}

private object SecureTokenStore {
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

private object TasklyAuthClient {
    val api: TasklyAuthApi by lazy {
        Retrofit.Builder()
            .baseUrl(API_URL)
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
