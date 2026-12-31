package org.canvasui.app.backend

import android.annotation.SuppressLint
import okhttp3.Credentials
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.canvasui.app.core.model.AuthType
import org.canvasui.app.core.model.ServerProfile
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

object OkHttpFactory {

    fun createClient(profile: ServerProfile): OkHttpClient {
        val authInterceptor = Interceptor { chain ->
            val builder = chain.request().newBuilder()
                // Friendly headers for common reverse-proxy tunnels (mirrors Acly's ComfyClient)
                .header("ngrok-skip-browser-warning", "69420")
                .header("skip_zrok_interstitial", "69420")

            when (profile.authType) {
                AuthType.NONE -> Unit
                AuthType.BEARER -> {
                    val token = profile.bearerToken.trim()
                    if (token.isNotEmpty()) {
                        builder.header("Authorization", "Bearer $token")
                    }
                }
                AuthType.BASIC -> {
                    if (profile.basicUsername.isNotEmpty() || profile.basicPassword.isNotEmpty()) {
                        val cred = Credentials.basic(profile.basicUsername, profile.basicPassword)
                        builder.header("Authorization", cred)
                    }
                }
                AuthType.CUSTOM_HEADERS -> {
                    profile.customHeaders.forEach { header ->
                        val name = header.name.trim()
                        if (name.isNotEmpty()) {
                            builder.header(name, header.value)
                        }
                    }
                }
            }
            chain.proceed(builder.build())
        }

        val builder = OkHttpClient.Builder()
            .addInterceptor(authInterceptor)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)

        if (profile.trustSelfSignedTls) {
            applyOptInSelfSignedTls(builder)
        }

        return builder.build()
    }

    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private fun applyOptInSelfSignedTls(builder: OkHttpClient.Builder) {
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }
        builder.sslSocketFactory(sslContext.socketFactory, trustManager)
        builder.hostnameVerifier { _, _ -> true }
    }
}
