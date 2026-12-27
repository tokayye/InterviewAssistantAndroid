package com.interviewassistant.android

import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/** Test-only self-signed TLS identity loaded from a PKCS12 resource generated for unit tests. */
internal class JomiTestTlsIdentity(
    val keyStore: KeyStore,
    val password: CharArray,
    val certificate: X509Certificate,
    val privateKey: PrivateKey,
    val fingerprint: String,
) {
    fun newServerContext(): SSLContext {
        val keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keyManagerFactory.init(keyStore, password)
        return SSLContext.getInstance("TLS").apply {
            init(keyManagerFactory.keyManagers, null, null)
        }
    }

    companion object {
        fun load(resourceName: String, password: String = "changeit"): JomiTestTlsIdentity {
            val keyStore = KeyStore.getInstance("PKCS12")
            val stream = JomiTestTlsIdentity::class.java.getResourceAsStream("/$resourceName")
                ?: error("Missing test TLS resource $resourceName")
            stream.use { keyStore.load(it, password.toCharArray()) }
            val alias = keyStore.aliases().toList().first()
            val privateKey = keyStore.getKey(alias, password.toCharArray()) as PrivateKey
            val certificate = keyStore.getCertificate(alias) as X509Certificate
            return JomiTestTlsIdentity(
                keyStore = keyStore,
                password = password.toCharArray(),
                certificate = certificate,
                privateKey = privateKey,
                fingerprint = jomiCertificateSha256Hex(certificate),
            )
        }
    }
}
