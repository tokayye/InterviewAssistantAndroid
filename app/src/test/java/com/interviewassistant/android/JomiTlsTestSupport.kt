package com.interviewassistant.android

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/** Test-only self-signed TLS identity loaded from a PKCS12 resource or generated in memory. */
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

        /**
         * Generates an ephemeral self-signed identity matching the shape of the Windows 1.5.1
         * Jomi host certificate: ECDSA P-256 key, SHA256withECDSA signature, CN=Jomi, IP SAN
         * entries, CA=false, digitalSignature key usage, serverAuth EKU and a short validity
         * window (notBefore now-5m, notAfter now+1d). The private key lives only in memory for
         * the duration of the test and is never written to disk or committed.
         */
        fun generateWindowsStyle(
            ipAddresses: List<String>,
            validFrom: Date = Date(System.currentTimeMillis() - 5 * 60_000L),
            validUntil: Date = Date(System.currentTimeMillis() + 24 * 60 * 60_000L),
        ): JomiTestTlsIdentity {
            require(ipAddresses.isNotEmpty()) { "At least one IP SAN is required" }
            val keyPairGenerator = KeyPairGenerator.getInstance("EC")
            keyPairGenerator.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
            val keyPair = keyPairGenerator.generateKeyPair()
            val certificateDer = JomiTestCertificateDer.buildSelfSigned(
                commonName = "Jomi",
                ipAddresses = ipAddresses,
                validFrom = validFrom,
                validUntil = validUntil,
                publicKeyEncoded = keyPair.public.encoded,
                sign = { bytes ->
                    Signature.getInstance("SHA256withECDSA").run {
                        initSign(keyPair.private)
                        update(bytes)
                        sign()
                    }
                },
            )
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(certificateDer.inputStream()) as X509Certificate
            certificate.verify(keyPair.public)
            val password = "changeit".toCharArray()
            val keyStore = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry("jomi", keyPair.private, password, arrayOf(certificate))
            }
            return JomiTestTlsIdentity(
                keyStore = keyStore,
                password = password,
                certificate = certificate,
                privateKey = keyPair.private,
                fingerprint = jomiCertificateSha256Hex(certificate),
            )
        }
    }
}

/**
 * Minimal DER encoder for an X.509 v3 self-signed ECDSA certificate. It uses only public JDK
 * APIs so the test suite needs no extra crypto dependency and no checked-in private keys.
 */
private object JomiTestCertificateDer {
    private const val OID_SHA256_WITH_ECDSA = "1.2.840.10045.4.3.2"
    private const val OID_COMMON_NAME = "2.5.4.3"
    private const val OID_SUBJECT_ALT_NAME = "2.5.29.17"
    private const val OID_BASIC_CONSTRAINTS = "2.5.29.19"
    private const val OID_KEY_USAGE = "2.5.29.15"
    private const val OID_EXT_KEY_USAGE = "2.5.29.37"
    private const val OID_SERVER_AUTH = "1.3.6.1.5.5.7.3.1"

    fun buildSelfSigned(
        commonName: String,
        ipAddresses: List<String>,
        validFrom: Date,
        validUntil: Date,
        publicKeyEncoded: ByteArray,
        sign: (ByteArray) -> ByteArray,
    ): ByteArray {
        val signatureAlgorithm = derSequence(derOid(OID_SHA256_WITH_ECDSA))
        val name = derSequence(
            derSet(derSequence(derOid(OID_COMMON_NAME), derUtf8String(commonName))),
        )
        val validity = derSequence(derUtcTime(validFrom), derUtcTime(validUntil))
        val subjectAltName = derExtension(
            OID_SUBJECT_ALT_NAME,
            critical = false,
            value = derSequence(
                *ipAddresses.map { derTlv(0x87, parseIpv4(it)) }.toTypedArray(),
            ),
        )
        val basicConstraints = derExtension(
            OID_BASIC_CONSTRAINTS,
            critical = true,
            value = derSequence(),
        )
        // DigitalSignature is bit 0 of KeyUsage; 7 unused bits in the final octet.
        val keyUsage = derExtension(
            OID_KEY_USAGE,
            critical = true,
            value = derBitString(byteArrayOf(0x80.toByte()), unusedBits = 7),
        )
        val extendedKeyUsage = derExtension(
            OID_EXT_KEY_USAGE,
            critical = false,
            value = derSequence(derOid(OID_SERVER_AUTH)),
        )
        val serial = BigInteger(127, SecureRandom()).max(BigInteger.ONE)
        val tbsCertificate = derSequence(
            derTlv(0xA0, derInteger(BigInteger.valueOf(2))),
            derInteger(serial),
            signatureAlgorithm,
            name,
            validity,
            name,
            publicKeyEncoded,
            derTlv(
                0xA3,
                derSequence(subjectAltName, basicConstraints, keyUsage, extendedKeyUsage),
            ),
        )
        val signatureValue = sign(tbsCertificate)
        return derSequence(
            tbsCertificate,
            signatureAlgorithm,
            derBitString(signatureValue),
        )
    }

    private fun derExtension(oid: String, critical: Boolean, value: ByteArray): ByteArray {
        val parts = ArrayList<ByteArray>(3)
        parts += derOid(oid)
        if (critical) parts += derTlv(0x01, byteArrayOf(0xFF.toByte()))
        parts += derOctetString(value)
        return derSequence(*parts.toTypedArray())
    }

    private fun parseIpv4(host: String): ByteArray {
        val octets = host.split('.').map { it.toIntOrNull() }
        require(octets.size == 4 && octets.all { it != null && it in 0..255 }) {
            "Invalid IPv4 SAN literal: $host"
        }
        return byteArrayOf(
            octets[0]!!.toByte(),
            octets[1]!!.toByte(),
            octets[2]!!.toByte(),
            octets[3]!!.toByte(),
        )
    }

    private fun derUtcTime(date: Date): ByteArray {
        val format = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTlv(0x17, format.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun derUtf8String(text: String): ByteArray = derTlv(0x0C, text.toByteArray(Charsets.UTF_8))

    private fun derOctetString(bytes: ByteArray): ByteArray = derTlv(0x04, bytes)

    private fun derBitString(bytes: ByteArray, unusedBits: Int = 0): ByteArray =
        derTlv(0x03, byteArrayOf(unusedBits.toByte()) + bytes)

    private fun derInteger(value: BigInteger): ByteArray = derTlv(0x02, value.toByteArray())

    private fun derOid(dotted: String): ByteArray {
        val arcs = dotted.split('.').map { it.toLong() }
        require(arcs.size >= 2) { "Invalid OID: $dotted" }
        val output = ByteArrayOutputStream()
        output.write((arcs[0] * 40 + arcs[1]).toInt())
        for (index in 2 until arcs.size) {
            var remaining = arcs[index]
            val encoded = ArrayDeque<Int>()
            encoded.addFirst((remaining and 0x7F).toInt())
            remaining = remaining ushr 7
            while (remaining > 0) {
                encoded.addFirst(((remaining and 0x7F) or 0x80).toInt())
                remaining = remaining ushr 7
            }
            for (byte in encoded) output.write(byte)
        }
        return derTlv(0x06, output.toByteArray())
    }

    private fun derSequence(vararg parts: ByteArray): ByteArray = derTlv(0x30, concat(parts))

    private fun derSet(vararg parts: ByteArray): ByteArray = derTlv(0x31, concat(parts))

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val length = derLength(content.size)
        return ByteArray(1 + length.size + content.size).also { result ->
            result[0] = tag.toByte()
            System.arraycopy(length, 0, result, 1, length.size)
            System.arraycopy(content, 0, result, 1 + length.size, content.size)
        }
    }

    private fun derLength(length: Int): ByteArray {
        if (length < 0x80) return byteArrayOf(length.toByte())
        var remaining = length
        val bytes = ArrayList<Byte>()
        while (remaining > 0) {
            bytes.add(0, (remaining and 0xFF).toByte())
            remaining = remaining ushr 8
        }
        return byteArrayOf((0x80 or bytes.size).toByte()) + bytes.toByteArray()
    }

    private fun concat(parts: Array<out ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        for (part in parts) output.write(part)
        return output.toByteArray()
    }
}
