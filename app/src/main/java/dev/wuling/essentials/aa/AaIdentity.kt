package dev.wuling.essentials.aa

import android.content.Context
import android.util.Base64
import android.util.Log
import java.io.File
import java.security.KeyFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Locale
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Android Auto head-unit receiver TLS identity loader.
 * Looks up externalFilesDir/aa/headunit.{crt,key} first, then assets/aa/headunit.{crt,key}.
 *
 * Adapted from alimorgaan/AA-Bridge (GPL-3.0); uses android.util.Base64 for minSdk 24.
 */
object AaIdentity {
    private const val TAG = "WulingAA"
    private const val ASSET_DIR = "aa"
    private const val CERT_NAME = "headunit.crt"
    private const val KEY_NAME = "headunit.key"
    private val PASSWORD = "wulingaa".toCharArray()

    class Loaded(
        val chain: List<X509Certificate>,
        val key: PrivateKey,
        val source: String,
    ) {
        val leaf: X509Certificate get() = chain.first()

        val sslContextLeafOnly: SSLContext by lazy { buildSslContext(listOf(leaf)) }

        fun describe(): String =
            "identity from $source: leaf='${leaf.subjectX500Principal.name}' " +
                "sha256=${fingerprint(leaf)} chain=${chain.size} key=${key.algorithm}"

        private fun buildSslContext(presentChain: List<X509Certificate>): SSLContext {
            val ks = KeyStore.getInstance("PKCS12").apply { load(null, null) }
            ks.setKeyEntry("aa-headunit", key, PASSWORD, presentChain.toTypedArray())
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(ks, PASSWORD)
            val trust = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            return SSLContext.getInstance("TLS").apply {
                init(kmf.keyManagers, arrayOf(trust), SecureRandom())
            }
        }
    }

    @Volatile
    private var cached: Loaded? = null

    @Synchronized
    fun load(context: Context): Loaded =
        cached ?: build(context).also { cached = it }

    fun isAvailable(context: Context): Boolean = runCatching { load(context) }.isSuccess

    private fun build(context: Context): Loaded {
        val certs = readWithSource(context, CERT_NAME)
            ?: error("Missing $CERT_NAME in externalFilesDir/$ASSET_DIR or assets/$ASSET_DIR")
        val keyBytes = readWithSource(context, KEY_NAME)
            ?: error("Missing $KEY_NAME in externalFilesDir/$ASSET_DIR or assets/$ASSET_DIR")

        val chain = parseChain(certs.first)
        val key = parseKey(keyBytes.first)
        return Loaded(chain, key, certs.second).also { Log.i(TAG, it.describe()) }
    }

    private fun readWithSource(context: Context, name: String): Pair<ByteArray, String>? {
        val external = File(File(context.getExternalFilesDir(null), ASSET_DIR), name)
        if (external.isFile && external.length() > 0) {
            return external.readBytes() to external.absolutePath
        }
        val fromAssets = runCatching {
            context.assets.open("$ASSET_DIR/$name").use { it.readBytes() }
        }.getOrNull()
        return fromAssets?.let { it to "assets/$ASSET_DIR/$name" }
    }

    private fun parseChain(pem: ByteArray): List<X509Certificate> {
        val factory = CertificateFactory.getInstance("X.509")
        val parsed = factory.generateCertificates(pem.inputStream()).map { it as X509Certificate }
        require(parsed.isNotEmpty()) { "Certificate file contained no certificates" }
        return parsed
    }

    private fun parseKey(pem: ByteArray): PrivateKey {
        val text = String(pem, Charsets.US_ASCII)
        require("BEGIN RSA PRIVATE KEY" !in text) {
            "$KEY_NAME is PKCS#1; re-encode as PKCS#8"
        }
        val der = Base64.decode(stripPem(text), Base64.DEFAULT)
        return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der))
    }

    private fun stripPem(text: String): String =
        text.lineSequence().filterNot { it.startsWith("-----") }.joinToString("")

    fun fingerprint(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256")
            .digest(cert.encoded)
            .joinToString(":") { String.format(Locale.US, "%02X", it) }
}
