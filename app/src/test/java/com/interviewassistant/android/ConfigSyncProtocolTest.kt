package com.interviewassistant.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

/**
 * AI-141 protocol tests, including fixed cross-platform vectors generated independently with
 * Node.js `crypto` (PBKDF2-HMAC-SHA256 + AES-256-GCM). The desktop receiver must be able to
 * decrypt these exact bytes and reproduce the same ciphertext from the same fixed inputs.
 */
class ConfigSyncProtocolTest {
    private val vectorPlaintext = """{"schemaVersion":1,"exportedAt":"2026-12-25T15:40:00+08:00","sourcePlatform":"android","sections":{"llm":true,"speech":true,"interviewPrep":true},"llm":{"activeProvider":"deepseek","baseUrl":"https://api.deepseek.com/v1","model":"deepseek-chat","apiKey":"vector-llm-key-aaaaaaaa","providers":[{"providerId":"deepseek","displayName":"DeepSeek","baseUrl":"https://api.deepseek.com/v1","model":"deepseek-chat","apiKey":"vector-llm-key-aaaaaaaa"},{"providerId":"custom-vector-1","displayName":"Vector Compatible","baseUrl":"https://llm.example.invalid/v1","model":"vector-chat-model","apiKey":"vector-custom-key-dddddddd"}]},"speech":{"engine":"doubao","doubaoAppId":"vector-app-id-bbbbbbbb","doubaoAccessToken":"vector-token-cccccccc","doubaoResourceId":"volc.bigasr.sauc.duration","doubaoCluster":"volcengine_input_common"},"interviewPrep":{"targetRole":"Android 开发工程师","jobDescription":"负责 Android 客户端开发与性能优化","companyName":"示例科技","companyInfo":"移动互联网 · 上海","resumeText":"示例简历：5 年 Android 开发经验，熟悉 Kotlin 与 Compose。","customContext":"回答简洁，先结论后要点","language":"zh-CN"}}"""

    private val vectorPassphrase = "vector-pass-cccc"
    private val vectorSaltHex = "000102030405060708090a0b0c0d0e0f"
    private val vectorNonceHex = "a0a1a2a3a4a5a6a7a8a9aaab"
    private val vectorDerivedKeyHex = "146ddc53d0b2ac3afe6e2cd69646f365e3188b8b36186a9b80741fea94390c76"
    private val vectorEnvelopeJson = """{"v":1,"mode":"passphrase","kdf":"pbkdf2-sha256","iter":100000,"salt":"AAECAwQFBgcICQoLDA0ODw==","nonce":"oKGio6Slpqeoqaqr","ct":"eOFkMTRUfY0ZKPkZohCwz05LAts+QmqLhg0QMLXbHNhlFy9oxZ6+3F0NkbHLTU8MvUq7CPaQahnKaXQWi3d//MxTXMH8DXBNGm99Y36Za8KLvAzeD79e8n2UXUtDDcfLvtXaMXO0B2KbEE9bbNsTpqKvsvmwyksEqZkUTs9QD1br3evZWhJimGQEXESsCyvxbwYGOqFSR3v/NcDAr12pSvruboxvN0P9czstytBsucI4iH54dQXKfuNyamu9UKItomOrPgiRldMuFDGNST3n5Y2BtsYJ1oCSrxVs/PJuvOacZpmGEEpGHgBzsaXSqtZjFp5EQ4Cib3z64IKj3p6iWNvkoK/5Kw8ezWXAkM8rWtos0g5zVHNW4V4+UGKn5hugNkEbMlW/a/5Wh+h9IoplAg8Cb/EWBKYcYul5gGPPXq3JJnQmPQS4JRmE63bqSwKy45voKxh/dTsW8VOd88COw3FuquqjGPQHmYJZfrdxzQ8PogTp7AlbGC6dkgcAPU+CknEaBuK/AVBzEmHqnE865RIMxwW4SFnKUeNdxuGQdOuZX34nWwyIe7WtIrRAkekOQeA/y+vc/lAVyyZUhgyV2b6kTPjBRi4cZPxNAooTSO2F2o/Dot0hAZOPl1k0CffzApkNZR/eUO5Gzv/Pku9kyTwxLBKAT3sX2zldu79Zv1CuD1WdkWv8dC6LV08VZKDb70vPls4fAClNiFiPNDnScXQbrf73Nn3tYuhJ++ZCpRgrusar8VwzdYesqRg9dIkeuWg0EDaI14zizJ0MIBx9dA98bc+bnQk6PHUqde8Da2qa7J5BoR8ckF0MafQ5GCMBJuLktXiotwzpr1XuiLCHPZfODPXNxAisnDWH1NMZ2ys1lmVNfcMjeBoswb7mSuwBbEU3zwlV4j0UYDDTrn87lqtIQ9Lk64dgQgf1Gx/8uGqsPIu4kErLIhGbjogT7ugY2D+Rfnw/G+SlBAW+H/AXOdltuRJaZ3IwOZy64FOSOoOJDNzM2+1mAU7z37jzDePARFPX4OgqYjeqrywExsuz1R6vX3f3RyjbP+i0pVwp9i8KTuukAc4iKkb6oYyqnZQ2VX/WAB0ZxFX4HqaJWYuNVikNcbAD75ggt93Nahnca0fepHsiNkczVysdFOzGysw3Bj2D+gA4grX+vJPC9ZrMZ1TB/ZqlY0g25QGLebcwx0Y0/Rxq3mXHuhBPW11BhZnZSkgmFc/LmLHNSbqYYQm911P0Rl+gyPntwpxNSereo/j0HJMSn0j5C9h1eXCgqrOqa6xEtkFo8HznrHFZ4cKR4gxpftJlvbqpoPHmy0XYBsIguOFRh8+GEmm9I6n80KA8GbF2Pxd0ku/rrnQfVJaZNC1xPf2IwocRXnYseeeLQa71U5Ltz7m7mh7y+Ji1HUmWG/KS2eEVFmr826usoNIsrXZq9Xy0ygGndY777oTPzh0P0+wMXIW1+gWfPXwpfyyXA6q59R3viKd19OxP3hDLqXtdT6pbHLOUIApRAD4SwANWJgYdagPFY3N49EFtyq+wIg/EeHrrKbTqzVHJsUy4Mdx2ZgYzaQ==","tag":"sOT/JPuSX8fQd+G91TRnyg=="}"""
    private val vectorIasyncText = "IASYNC1:eyJ2IjoxLCJtb2RlIjoicGFzc3BocmFzZSIsImtkZiI6InBia2RmMi1zaGEyNTYiLCJpdGVyIjoxMDAwMDAsInNhbHQiOiJBQUVDQXdRRkJnY0lDUW9MREEwT0R3PT0iLCJub25jZSI6Im9LR2lvNlNscHFlb3FhcXIiLCJjdCI6ImVPRmtNVFJVZlkwWktQa1pvaEN3ejA1TEF0cytRbXFMaGcwUU1MWGJITmhsRnk5b3haNiszRjBOa2JITFRVOE12VXE3Q1BhUWFobkthWFFXaTNkLy9NeFRYTUg4RFhCTkdtOTlZMzZaYThLTHZBemVENzllOG4yVVhVdEREY2ZMdnRYYU1YTzBCMktiRUU5YmJOc1RwcUt2c3Ztd3lrc0VxWmtVVHM5UUQxYnIzZXZaV2hKaW1HUUVYRVNzQ3l2eGJ3WUdPcUZTUjN2L05jREFyMTJwU3ZydWJveHZOMFA5Y3pzdHl0QnN1Y0k0aUg1NGRRWEtmdU55YW11OVVLSXRvbU9yUGdpUmxkTXVGREdOU1QzbjVZMkJ0c1lKMW9DU3J4VnMvUEp1dk9hY1pwbUdFRXBHSGdCenNhWFNxdFpqRnA1RVE0Q2liM3o2NElLajNwNmlXTnZrb0svNUt3OGV6V1hBa004cld0b3MwZzV6VkhOVzRWNCtVR0tuNWh1Z05rRWJNbFcvYS81V2graDlJb3BsQWc4Q2IvRVdCS1ljWXVsNWdHUFBYcTNKSm5RbVBRUzRKUm1FNjNicVN3S3k0NXZvS3hoL2RUc1c4Vk9kODhDT3czRnVxdXFqR1BRSG1ZSlpmcmR4elE4UG9nVHA3QWxiR0M2ZGtnY0FQVStDa25FYUJ1Sy9BVkJ6RW1IcW5FODY1UklNeHdXNFNGbktVZU5keHVHUWRPdVpYMzRuV3d5SWU3V3RJclJBa2VrT1FlQS95K3ZjL2xBVnl5WlVoZ3lWMmI2a1RQakJSaTRjWlB4TkFvb1RTTzJGMm8vRG90MGhBWk9QbDFrMENmZnpBcGtOWlIvZVVPNUd6di9Qa3U5a3lUd3hMQktBVDNzWDJ6bGR1NzladjFDdUQxV2RrV3Y4ZEM2TFYwOFZaS0RiNzB2UGxzNGZBQ2xOaUZpUE5EblNjWFFicmY3M05uM3RZdWhKKytaQ3BSZ3J1c2FyOFZ3emRZZXNxUmc5ZElrZXVXZzBFRGFJMTR6aXpKME1JQng5ZEE5OGJjK2JuUWs2UEhVcWRlOERhMnFhN0o1Qm9SOGNrRjBNYWZRNUdDTUJKdUxrdFhpb3R3enByMVh1aUxDSFBaZk9EUFhOeEFpc25EV0gxTk1aMnlzMWxtVk5mY01qZUJvc3diN21TdXdCYkVVM3p3bFY0ajBVWUREVHJuODdscXRJUTlMazY0ZGdRZ2YxR3gvOHVHcXNQSXU0a0VyTEloR2Jqb2dUN3VnWTJEK1JmbncvRytTbEJBVytIL0FYT2RsdHVSSmFaM0l3T1p5NjRGT1NPb09KRE56TTIrMW1BVTd6MzdqekRlUEFSRlBYNE9ncVlqZXFyeXdFeHN1ejFSNnZYM2YzUnlqYlAraTBwVndwOWk4S1R1dWtBYzRpS2tiNm9ZeXFuWlEyVlgvV0FCMFp4Rlg0SHFhSldZdU5WaWtOY2JBRDc1Z2d0OTNOYWhuY2EwZmVwSHNpTmtjelZ5c2RGT3pHeXN3M0JqMkQrZ0E0Z3JYK3ZKUEM5WnJNWjFUQi9acWxZMGcyNVFHTGViY3d4MFkwL1J4cTNtWEh1aEJQVzExQmhablpTa2dtRmMvTG1MSE5TYnFZWVFtOTExUDBSbCtneVBudHdweE5TZXJlby9qMEhKTVNuMGo1QzloMWVYQ2dxck9xYTZ4RXRrRm84SHpuckhGWjRjS1I0Z3hwZnRKbHZicXBvUEhteTBYWUJzSWd1T0ZSaDgrR0VtbTlJNm44MEtBOEdiRjJQeGQwa3UvcnJuUWZWSmFaTkMxeFBmMkl3b2NSWG5Zc2VlZUxRYTcxVTVMdHo3bTdtaDd5K0ppMUhVbVdHL0tTMmVFVkZtcjgyNnVzb05Jc3JYWnE5WHkweWdHbmRZNzc3b1RQemgwUDArd01YSVcxK2dXZlBYd3BmeXlYQTZxNTlSM3ZpS2QxOU94UDNoRExxWHRkVDZwYkhMT1VJQXBSQUQ0U3dBTldKZ1lkYWdQRlkzTjQ5RUZ0eXErd0lnL0VlSHJyS2JUcXpWSEpzVXk0TWR4MlpnWXphUT09IiwidGFnIjoic09UL0pQdVNYOGZRZCtHOTFUUm55Zz09In0="

    private val vectorLanKeyHex = "202122232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f"
    private val vectorLanKeyBase64Url = "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8"
    private val vectorLanCode = "123456"
    private val vectorLanNonceHex = "b0b1b2b3b4b5b6b7b8b9babb"
    private val vectorLanBodyJson = """{"v":1,"mode":"lan","nonce":"sLGys7S1tre4ubq7","ct":"TdhZJPpGpW9kaG+JalLzFKwCjrnvMORekjDKPJRTL+U2/2HG49AnFOxWLlntlKYU58PWTwA9MiJoLEf9c8gwHWC6xZ0gtbEQdOHtLHt0fOYR12NRMp9AWqJDq8TBtzpObevqSB+B/mk6mEAok/ptcwvYoHB9yumADFnOWyXNZCXBCajmQI0vpAJfAJUG2FaQhNvfrrQnvfyblj10JBOiTnD+Cq+Fa9gRRsEPm/upICndNngLxearmx121wsQy5xfy4Eq9d0o7C271+q9ayKg9L2sa7ByKvCRgcYG4+YJRKEVRH6bAOcWC0ysh1JLHCXcOzqo4pOb0FBMIO1OybpwLpNFw6sdk/0hSAv0qM0nlXiR9Mn1R4dLDrUreGssJquLPVz4Rx+8vJuVcFc5FhSG1Sb7Z7Jy21k/FuWVb43PoFsOh74NRn9JpmV31Gu2+I56IwHB+e+oCxlZmrDjbkEMLtWwHdkrNiMLBbASeJ39IkuW4AD4Lx1f6RXX51hcWJPbTOwro1yNAmB2f+3NQmuj3d3Zz116yxkdKs70aKUaXnhHRi197+uZrW6KeZjqQoPUR6+1jJJmb+tVEd1WU3xfraIhixy//5f7AI7EUiMrcYll6ArDUXFetfuNUtw/1oo1/FL5d+dM9HPkgwCl033hLaIG4o4aVTHP3UsJf5HEcJzjAga7oNh07u6VL6T6kHKVUeRydFxmJQxNO0ZXLgtn5kZ6JubqYmEW1Ex1Hqy2j/K/IptW9LZPJzx+kUpWlECvi4rn3670cY2X9UncaNOzg7nBkAW5358dnL0zNV5a5BXwtzy5Ijr35/30AA25OQdTw2WBRlYA69nQNNJxf/eb4BSxORt0EBvisYYvHTtL7+kUax/1tGX2NuQBa2BvrCRlCUyseDNMLdOcTdzn+RubqKOC7/p2y8MEXsylf1On/ugCK48RP7SQWID1gm+k8Rf2xXvK97++KWYUIbkgYF7RpsbMP6+4BBnBaovyjkNRCIuVayKDrjOy+VK/22EpG3RgdKBpny5okjsBqmVamwsNWWoRDi3U5aAv+0U7brprN/TdxCOE4nZq83Unn4q6wOYcpDS33j1oPEMZf82zuJWlmtBTXqGGEybAfz9X/CHNIWdV0p9ZyLtSMcY7gRdyDTOUa/Q46OUXgGpRoveoBj3KUzEcVukdLinX4Q16Lq4a4vpw8iZgM9IfmzimZ5/WLI+5ZwZfjfKokRbvL4ocOTgKS3SVsdDb9lWO1l1/OxIVe13OQwLPHj938MzNoWQzl0911mLo4QkuEN6LXozWLIQ3QfbfmUeGzTB5AQKlxfX8nUtLaDJAcHdyX6P4JxC4fauE14Qe5tnnA6+HuorZGRAqFPTEF08VH0QoHLFjXlZR3AmiZbnLEJEbXTW48fLoUE17ZW8NS6cCF5bZFIWtFdogVDtfG2SIaOgIGhBl7X+1Y+Bw2Y/U0DCH57cfgF2LVMek5i4KwAHgm97wbY6s2nmRN29pzusVdNkKN9c4n80vl/DL+LnnHnQM7wdqpCdZxMD0Si0UUmpw1ll027NrCQYKWDK184JLxg==","tag":"xgANOncTp1qLe2j7oJZjqw=="}"""
    private val vectorQrJson = """{"t":"ia-sync-v1","urls":["http://192.168.1.100:54321/sync","http://10.0.0.8:54321/sync"],"k":"ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8","code":"123456","exp":1798185000}"""

    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0)
        return ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    private fun bytesToHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun samplePayload(sections: ConfigSyncSections = ConfigSyncSections()) = ConfigSyncPayload(
        exportedAt = "2026-12-25T15:40:00+08:00",
        sections = sections,
        llm = ConfigSyncLlm(
            activeProvider = "deepseek",
            baseUrl = "https://api.deepseek.com/v1",
            model = "deepseek-chat",
            apiKey = "vector-llm-key-aaaaaaaa",
            providers = listOf(
                ConfigSyncProvider("deepseek", "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", "vector-llm-key-aaaaaaaa"),
                ConfigSyncProvider("custom-vector-1", "Vector Compatible", "https://llm.example.invalid/v1", "vector-chat-model", "vector-custom-key-dddddddd"),
            ),
        ),
        speech = ConfigSyncSpeech(
            engine = "doubao",
            doubaoAppId = "vector-app-id-bbbbbbbb",
            doubaoAccessToken = "vector-token-cccccccc",
            doubaoResourceId = "volc.bigasr.sauc.duration",
            doubaoCluster = "volcengine_input_common",
        ),
        interviewPrep = ConfigSyncInterviewPrep(
            targetRole = "Android 开发工程师",
            jobDescription = "负责 Android 客户端开发与性能优化",
            companyName = "示例科技",
            companyInfo = "移动互联网 · 上海",
            resumeText = "示例简历：5 年 Android 开发经验，熟悉 Kotlin 与 Compose。",
            customContext = "回答简洁，先结论后要点",
            language = "zh-CN",
        ),
    )

    @Test
    fun payloadSerializationMatchesProtocolSchema() {
        val json = samplePayload().toJson()
        assertEquals(1, json.getInt("schemaVersion"))
        assertEquals("2026-12-25T15:40:00+08:00", json.getString("exportedAt"))
        assertEquals("android", json.getString("sourcePlatform"))
        val sections = json.getJSONObject("sections")
        assertTrue(sections.getBoolean("llm"))
        assertTrue(sections.getBoolean("speech"))
        assertTrue(sections.getBoolean("interviewPrep"))
        val llm = json.getJSONObject("llm")
        assertEquals("deepseek", llm.getString("activeProvider"))
        assertEquals("https://api.deepseek.com/v1", llm.getString("baseUrl"))
        assertEquals("deepseek-chat", llm.getString("model"))
        assertEquals("vector-llm-key-aaaaaaaa", llm.getString("apiKey"))
        val providers = llm.getJSONArray("providers")
        assertEquals(2, providers.length())
        assertEquals("deepseek", providers.getJSONObject(0).getString("providerId"))
        assertEquals("DeepSeek", providers.getJSONObject(0).getString("displayName"))
        assertEquals("vector-chat-model", providers.getJSONObject(1).getString("model"))
        val speech = json.getJSONObject("speech")
        assertEquals("doubao", speech.getString("engine"))
        assertEquals("vector-app-id-bbbbbbbb", speech.getString("doubaoAppId"))
        assertEquals("vector-token-cccccccc", speech.getString("doubaoAccessToken"))
        assertEquals("volc.bigasr.sauc.duration", speech.getString("doubaoResourceId"))
        assertEquals("volcengine_input_common", speech.getString("doubaoCluster"))
        val prep = json.getJSONObject("interviewPrep")
        assertEquals("Android 开发工程师", prep.getString("targetRole"))
        assertEquals("负责 Android 客户端开发与性能优化", prep.getString("jobDescription"))
        assertEquals("示例科技", prep.getString("companyName"))
        assertEquals("移动互联网 · 上海", prep.getString("companyInfo"))
        assertEquals("示例简历：5 年 Android 开发经验，熟悉 Kotlin 与 Compose。", prep.getString("resumeText"))
        assertEquals("回答简洁，先结论后要点", prep.getString("customContext"))
        assertEquals("zh-CN", prep.getString("language"))
        val text = json.toString()
        assertFalse("Payload must be UTF-8 JSON without BOM", text.startsWith("\uFEFF"))
        assertFalse(text.contains("\uFEFF"))
        assertEquals(1, JSONObject(text).getInt("schemaVersion"))
    }

    @Test
    fun uncheckedSectionsAreSerializedAsEmptyObjects() {
        val json = samplePayload(ConfigSyncSections(llm = true, speech = false, interviewPrep = false)).toJson()
        assertTrue(json.getJSONObject("sections").getBoolean("llm"))
        assertFalse(json.getJSONObject("sections").getBoolean("speech"))
        assertFalse(json.getJSONObject("sections").getBoolean("interviewPrep"))
        assertEquals(2, json.getJSONObject("llm").getJSONArray("providers").length())
        assertEquals(0, json.getJSONObject("speech").length())
        assertEquals(0, json.getJSONObject("interviewPrep").length())
        val text = json.toString()
        assertFalse(text.contains("vector-token-cccccccc"))
        assertFalse(text.contains("示例简历"))
        assertTrue(text.contains("vector-llm-key-aaaaaaaa"))

        val onlyPrep = samplePayload(ConfigSyncSections(llm = false, speech = false, interviewPrep = true)).toJson()
        assertEquals(0, onlyPrep.getJSONObject("llm").length())
        assertEquals(0, onlyPrep.getJSONObject("speech").length())
        assertTrue(onlyPrep.getJSONObject("interviewPrep").getString("resumeText").isNotEmpty())
    }

    @Test
    fun passphraseFixedVectorMatchesIndependentNodeJsCrypto() {
        val salt = hexToBytes(vectorSaltHex)
        val nonce = hexToBytes(vectorNonceHex)
        val derived = ConfigSyncCrypto.derivePassphraseKey(vectorPassphrase, salt)
        assertEquals(vectorDerivedKeyHex, bytesToHex(derived))
        assertEquals(32, derived.size)

        val text = ConfigSyncCrypto.encryptPassphrase(
            plaintextJson = vectorPlaintext,
            passphrase = vectorPassphrase,
            salt = salt,
            nonce = nonce,
        )
        assertEquals(vectorIasyncText, text)
        assertTrue(text.startsWith("IASYNC1:"))
        assertEquals(vectorPlaintext, ConfigSyncCrypto.decryptPassphrase(text, vectorPassphrase))

        val decodedEnvelope = String(
            Base64.getDecoder().decode(text.removePrefix("IASYNC1:")),
            Charsets.UTF_8,
        )
        assertEquals(vectorEnvelopeJson, decodedEnvelope)
        val envelopeJson = JSONObject(decodedEnvelope)
        assertEquals(1, envelopeJson.getInt("v"))
        assertEquals("passphrase", envelopeJson.getString("mode"))
        assertEquals("pbkdf2-sha256", envelopeJson.getString("kdf"))
        assertEquals(100000, envelopeJson.getInt("iter"))
        assertEquals(16, Base64.getDecoder().decode(envelopeJson.getString("salt")).size)
        assertEquals(12, Base64.getDecoder().decode(envelopeJson.getString("nonce")).size)
        assertEquals(16, Base64.getDecoder().decode(envelopeJson.getString("tag")).size)

        // Canonical envelope serializer used on the wire produces the exact vector JSON.
        val envelope = ConfigSyncPassphraseEnvelope(
            salt = envelopeJson.getString("salt"),
            nonce = envelopeJson.getString("nonce"),
            ct = envelopeJson.getString("ct"),
            tag = envelopeJson.getString("tag"),
        )
        assertEquals(vectorEnvelopeJson, envelope.toJsonString())
    }

    @Test
    fun passphraseRoundTripUsesRandomSaltAndNonce() {
        val first = ConfigSyncCrypto.encryptPassphrase(vectorPlaintext, "roundtrip-pass")
        val second = ConfigSyncCrypto.encryptPassphrase(vectorPlaintext, "roundtrip-pass")
        assertNotEquals(first, second)
        assertEquals(vectorPlaintext, ConfigSyncCrypto.decryptPassphrase(first, "roundtrip-pass"))
        assertEquals(vectorPlaintext, ConfigSyncCrypto.decryptPassphrase("  \n$second\t ", "roundtrip-pass"))
        val envelope = JSONObject(String(Base64.getDecoder().decode(first.removePrefix("IASYNC1:")), Charsets.UTF_8))
        assertEquals(100000, envelope.getInt("iter"))
        assertEquals(16, Base64.getDecoder().decode(envelope.getString("salt")).size)
        assertEquals(12, Base64.getDecoder().decode(envelope.getString("nonce")).size)
        assertEquals(16, Base64.getDecoder().decode(envelope.getString("tag")).size)
    }

    @Test
    fun passphraseDecryptRejectsWrongPassphraseTamperingAndBadMetadata() {
        val wrong = runCatching { ConfigSyncCrypto.decryptPassphrase(vectorIasyncText, "wrong-pass") }
            .exceptionOrNull()
        assertTrue(wrong is ConfigSyncException)
        assertEquals(ConfigSyncErrorCode.DECRYPT_FAILED, (wrong as ConfigSyncException).code)
        assertFalse(wrong.message.orEmpty().contains("vector-pass-cccc"))
        assertFalse(wrong.message.orEmpty().contains(vectorPlaintext))

        val weak = runCatching { ConfigSyncCrypto.encryptPassphrase(vectorPlaintext, "abc") }.exceptionOrNull()
        assertTrue(weak is ConfigSyncException)
        assertEquals(ConfigSyncErrorCode.WEAK_PASSPHRASE, (weak as ConfigSyncException).code)

        val envelope = JSONObject(vectorEnvelopeJson)
        val tag = Base64.getDecoder().decode(envelope.getString("tag"))
        tag[0] = (tag[0].toInt() xor 0x01).toByte()
        val tampered = envelope.put("tag", Base64.getEncoder().encodeToString(tag))
        val tamperedText = "IASYNC1:" + Base64.getEncoder().encodeToString(tampered.toString().toByteArray(Charsets.UTF_8))
        val tamperFailure = runCatching { ConfigSyncCrypto.decryptPassphrase(tamperedText, vectorPassphrase) }.exceptionOrNull()
        assertTrue(tamperFailure is ConfigSyncException)
        assertEquals(ConfigSyncErrorCode.DECRYPT_FAILED, (tamperFailure as ConfigSyncException).code)

        val badVersion = JSONObject(vectorEnvelopeJson).put("v", 2)
        val badVersionText = "IASYNC1:" + Base64.getEncoder().encodeToString(badVersion.toString().toByteArray(Charsets.UTF_8))
        val versionFailure = runCatching { ConfigSyncCrypto.decryptPassphrase(badVersionText, vectorPassphrase) }.exceptionOrNull()
        assertTrue(versionFailure is ConfigSyncException)
        assertEquals(ConfigSyncErrorCode.UNSUPPORTED_VERSION, (versionFailure as ConfigSyncException).code)

        val badIter = JSONObject(vectorEnvelopeJson).put("iter", 1000)
        val badIterText = "IASYNC1:" + Base64.getEncoder().encodeToString(badIter.toString().toByteArray(Charsets.UTF_8))
        val iterFailure = runCatching { ConfigSyncCrypto.decryptPassphrase(badIterText, vectorPassphrase) }.exceptionOrNull()
        assertTrue(iterFailure is ConfigSyncException)
        assertEquals(ConfigSyncErrorCode.INVALID_ENVELOPE, (iterFailure as ConfigSyncException).code)

        val prefixFailure = runCatching { ConfigSyncCrypto.decryptPassphrase("NOTASYNC:" + "abc", vectorPassphrase) }.exceptionOrNull()
        assertTrue(prefixFailure is ConfigSyncException)
        assertEquals(ConfigSyncErrorCode.INVALID_ENVELOPE, (prefixFailure as ConfigSyncException).code)

        val garbageFailure = runCatching { ConfigSyncCrypto.decryptPassphrase("IASYNC1:%%%not-base64%%%", vectorPassphrase) }.exceptionOrNull()
        assertTrue(garbageFailure is ConfigSyncException)
        assertEquals(ConfigSyncErrorCode.INVALID_ENVELOPE, (garbageFailure as ConfigSyncException).code)
    }

    @Test
    fun lanFixedVectorMatchesIndependentNodeJsCrypto() {
        val key = hexToBytes(vectorLanKeyHex)
        val nonce = hexToBytes(vectorLanNonceHex)
        assertEquals(vectorLanKeyBase64Url, Base64.getUrlEncoder().withoutPadding().encodeToString(key))
        val body = ConfigSyncCrypto.encryptLanBody(vectorPlaintext, key, vectorLanCode, nonce)
        assertEquals(vectorLanBodyJson, body)
        assertEquals(vectorPlaintext, ConfigSyncCrypto.decryptLanBody(body, key, vectorLanCode))

        val wrongCode = runCatching { ConfigSyncCrypto.decryptLanBody(body, key, "654321") }.exceptionOrNull()
        assertTrue(wrongCode is ConfigSyncException)
        assertEquals(ConfigSyncErrorCode.DECRYPT_FAILED, (wrongCode as ConfigSyncException).code)

        val wrongKey = key.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        val wrongKeyFailure = runCatching { ConfigSyncCrypto.decryptLanBody(body, wrongKey, vectorLanCode) }.exceptionOrNull()
        assertTrue(wrongKeyFailure is ConfigSyncException)
        assertEquals(ConfigSyncErrorCode.DECRYPT_FAILED, (wrongKeyFailure as ConfigSyncException).code)
    }

    @Test
    fun lanRoundTripUsesRandomNonceAndAadBoundToCode() {
        val key = hexToBytes(vectorLanKeyHex)
        val first = ConfigSyncCrypto.encryptLanBody(vectorPlaintext, key, vectorLanCode)
        val second = ConfigSyncCrypto.encryptLanBody(vectorPlaintext, key, vectorLanCode)
        assertNotEquals(first, second)
        assertEquals(vectorPlaintext, ConfigSyncCrypto.decryptLanBody(first, key, vectorLanCode))
        val json = JSONObject(first)
        assertEquals(1, json.getInt("v"))
        assertEquals("lan", json.getString("mode"))
        assertEquals(12, Base64.getDecoder().decode(json.getString("nonce")).size)
        assertEquals(16, Base64.getDecoder().decode(json.getString("tag")).size)
        assertFalse(first.contains("vector-llm-key-aaaaaaaa"))
        assertFalse(first.contains("示例简历"))
    }

    @Test
    fun qrPairingParsesValidPayloadAndEmbeddedPasteText() {
        val result = parseConfigSyncPairing(vectorQrJson, nowEpochSeconds = 1798184900L)
        assertTrue(result is ConfigSyncPairingResult.Success)
        val pairing = (result as ConfigSyncPairingResult.Success).pairing
        assertEquals(listOf("http://192.168.1.100:54321/sync", "http://10.0.0.8:54321/sync"), pairing.urls)
        assertEquals(vectorLanKeyHex, bytesToHex(pairing.key))
        assertEquals(32, pairing.key.size)
        assertEquals("123456", pairing.code)
        assertEquals(1798185000L, pairing.expiresAtEpochSeconds)
        assertFalse(pairing.toString().contains("123456"))
        assertFalse(pairing.toString().contains(vectorLanKeyBase64Url))

        val pasted = parseConfigSyncPairing("  Pairing info:\n$vectorQrJson\n", 1798184999L)
        assertTrue(pasted is ConfigSyncPairingResult.Success)
        assertEquals(pairing, (pasted as ConfigSyncPairingResult.Success).pairing)
    }

    @Test
    fun qrPairingRejectsExpiredInvalidAndNonPrivatePayloads() {
        assertEquals(
            ConfigSyncPairingError.EXPIRED,
            (parseConfigSyncPairing(vectorQrJson, 1798185000L) as ConfigSyncPairingResult.Failure).error,
        )
        assertEquals(
            ConfigSyncPairingError.EXPIRED,
            (parseConfigSyncPairing(vectorQrJson, 1798185001L) as ConfigSyncPairingResult.Failure).error,
        )
        assertEquals(
            ConfigSyncPairingError.UNSUPPORTED_VERSION,
            (parseConfigSyncPairing("""{"t":"ia-sync-v2","urls":["http://192.168.1.2:1/sync"],"k":"$vectorLanKeyBase64Url","code":"123456","exp":1798185000}""", 1798184000L) as ConfigSyncPairingResult.Failure).error,
        )
        assertEquals(
            ConfigSyncPairingError.INVALID_FORMAT,
            (parseConfigSyncPairing("not json", 1798184000L) as ConfigSyncPairingResult.Failure).error,
        )
        assertEquals(
            ConfigSyncPairingError.INVALID_FORMAT,
            (parseConfigSyncPairing("""{"urls":["http://192.168.1.2:1/sync"],"k":"$vectorLanKeyBase64Url","code":"123456","exp":1798185000}""", 1798184000L) as ConfigSyncPairingResult.Failure).error,
        )
        assertEquals(
            ConfigSyncPairingError.INVALID_KEY,
            (parseConfigSyncPairing("""{"t":"ia-sync-v1","urls":["http://192.168.1.2:1/sync"],"k":"AAAA","code":"123456","exp":1798185000}""", 1798184000L) as ConfigSyncPairingResult.Failure).error,
        )
        assertEquals(
            ConfigSyncPairingError.INVALID_KEY,
            (parseConfigSyncPairing("""{"t":"ia-sync-v1","urls":["http://192.168.1.2:1/sync"],"k":"***","code":"123456","exp":1798185000}""", 1798184000L) as ConfigSyncPairingResult.Failure).error,
        )
        assertEquals(
            ConfigSyncPairingError.INVALID_CODE,
            (parseConfigSyncPairing("""{"t":"ia-sync-v1","urls":["http://192.168.1.2:1/sync"],"k":"$vectorLanKeyBase64Url","code":"12345","exp":1798185000}""", 1798184000L) as ConfigSyncPairingResult.Failure).error,
        )
        assertEquals(
            ConfigSyncPairingError.INVALID_CODE,
            (parseConfigSyncPairing("""{"t":"ia-sync-v1","urls":["http://192.168.1.2:1/sync"],"k":"$vectorLanKeyBase64Url","code":"abcdef","exp":1798185000}""", 1798184000L) as ConfigSyncPairingResult.Failure).error,
        )
        assertEquals(
            ConfigSyncPairingError.INVALID_URL,
            (parseConfigSyncPairing("""{"t":"ia-sync-v1","urls":["http://8.8.8.8:80/sync"],"k":"$vectorLanKeyBase64Url","code":"123456","exp":1798185000}""", 1798184000L) as ConfigSyncPairingResult.Failure).error,
        )
        assertEquals(
            ConfigSyncPairingError.INVALID_URL,
            (parseConfigSyncPairing("""{"t":"ia-sync-v1","urls":["http://169.254.10.2:80/sync"],"k":"$vectorLanKeyBase64Url","code":"123456","exp":1798185000}""", 1798184000L) as ConfigSyncPairingResult.Failure).error,
        )
        assertEquals(
            ConfigSyncPairingError.INVALID_URL,
            (parseConfigSyncPairing("""{"t":"ia-sync-v1","urls":["http://192.168.1.2:80/other"],"k":"$vectorLanKeyBase64Url","code":"123456","exp":1798185000}""", 1798184000L) as ConfigSyncPairingResult.Failure).error,
        )
        assertEquals(
            ConfigSyncPairingError.INVALID_URL,
            (parseConfigSyncPairing("""{"t":"ia-sync-v1","urls":[],"k":"$vectorLanKeyBase64Url","code":"123456","exp":1798185000}""", 1798184000L) as ConfigSyncPairingResult.Failure).error,
        )
        // Mixed list keeps only valid private /sync endpoints.
        val mixed = parseConfigSyncPairing(
            """{"t":"ia-sync-v1","urls":["https://example.com/sync","http://192.168.1.2:8080/sync?x=1","http://172.16.0.5:9000/sync"],"k":"$vectorLanKeyBase64Url","code":"123456","exp":1798185000}""",
            1798184000L,
        )
        assertTrue(mixed is ConfigSyncPairingResult.Success)
        assertEquals(listOf("http://172.16.0.5:9000/sync"), (mixed as ConfigSyncPairingResult.Success).pairing.urls)
    }

    @Test
    fun urlValidationAllowsOnlyPrivateSyncEndpoints() {
        listOf(
            "http://192.168.1.100:54321/sync",
            "http://10.0.0.8:54321/sync",
            "http://172.16.0.1:8080/sync",
            "http://172.31.255.254:8080/sync",
            "http://127.0.0.1:8080/sync",
            "http://localhost:8080/sync",
            "https://192.168.1.20:8443/sync",
            "http://192.168.1.20:8080/api/sync",
        ).forEach { assertTrue("expected valid: $it", isValidConfigSyncUrl(it)) }
        listOf(
            "http://8.8.8.8:8080/sync",
            "http://169.254.1.2:8080/sync",
            "http://172.32.0.1:8080/sync",
            "http://192.169.1.1:8080/sync",
            "http://0.0.0.0:8080/sync",
            "http://192.168.1.20:8080/other",
            "http://192.168.1.20:8080/sync?token=1",
            "http://user@192.168.1.20:8080/sync",
            "http://192.168.1.20:8080/sync#frag",
            "ftp://192.168.1.20/sync",
            "http://example.com/sync",
            "not-a-url",
        ).forEach { assertFalse("expected invalid: $it", isValidConfigSyncUrl(it)) }
    }

    @Test
    fun redactionHidesSecretsAcrossPreviewRedactedJsonAndToString() {
        val payload = samplePayload()
        val secrets = listOf(
            "vector-llm-key-aaaaaaaa",
            "vector-custom-key-dddddddd",
            "vector-token-cccccccc",
            "vector-app-id-bbbbbbbb",
            "示例简历：5 年 Android 开发经验",
            "负责 Android 客户端开发与性能优化",
            "回答简洁，先结论后要点",
        )
        val preview = ConfigSyncPreview.from(payload)
        assertTrue(preview.llmIncluded)
        assertTrue(preview.includesLlmApiKey)
        assertTrue(preview.includesDoubaoCredentials)
        assertEquals("Android 开发工程师", preview.targetRole)
        assertEquals(payload.interviewPrep.resumeText.length, preview.resumeChars)
        assertTrue(preview.providerNames.contains("DeepSeek"))
        val previewText = preview.toString()
        val redactedJsonText = payload.redactedJson().toString()
        val toStrings = listOf(
            payload.toString(),
            payload.llm.toString(),
            payload.llm.providers.first().toString(),
            payload.speech.toString(),
            payload.interviewPrep.toString(),
            previewText,
            redactedJsonText,
        )
        secrets.forEach { secret ->
            assertFalse("Preview leaked secret", previewText.contains(secret))
            assertFalse("Redacted JSON leaked secret", redactedJsonText.contains(secret))
            toStrings.forEach { text -> assertFalse("toString leaked secret", text.contains(secret)) }
        }
        assertTrue(redactedJsonText.contains("[REDACTED]"))
        assertTrue(redactedJsonText.contains("[REDACTED:${payload.interviewPrep.resumeText.length} chars]"))

        // Unchecked groups are absent from the redacted preview too.
        val llmOnlyPreview = ConfigSyncPreview.from(payload.copy(sections = ConfigSyncSections(llm = true, speech = false, interviewPrep = false)))
        assertFalse(llmOnlyPreview.speechIncluded)
        assertFalse(llmOnlyPreview.interviewPrepIncluded)
        assertEquals(0, llmOnlyPreview.resumeChars)
        assertEquals("", llmOnlyPreview.targetRole)
        assertFalse(llmOnlyPreview.includesDoubaoCredentials)
    }

    @Test
    fun errorMessagesNeverContainUserSecrets() {
        val plaintext = "{\"secret\":\"resume-private-text\"}"
        val failures = listOf(
            runCatching { ConfigSyncCrypto.encryptPassphrase(plaintext, "ab") }.exceptionOrNull(),
            runCatching { ConfigSyncCrypto.decryptPassphrase(vectorIasyncText, "wrong-pass-123") }.exceptionOrNull(),
            runCatching { ConfigSyncCrypto.decryptPassphrase("IASYNC1:bad", vectorPassphrase) }.exceptionOrNull(),
            runCatching { ConfigSyncCrypto.encryptLanBody(plaintext, ByteArray(31), "123456") }.exceptionOrNull(),
            runCatching { ConfigSyncCrypto.decryptLanBody("{}", hexToBytes(vectorLanKeyHex), "123456") }.exceptionOrNull(),
        )
        failures.forEach { failure ->
            assertNotNull(failure)
            assertTrue(failure is ConfigSyncException)
            val message = failure?.message.orEmpty()
            assertFalse(message.contains("resume-private-text"))
            assertFalse(message.contains("wrong-pass-123"))
            assertFalse(message.contains(vectorPassphrase))
            assertFalse(message.contains(vectorIasyncText))
            assertFalse(message.contains(vectorLanKeyHex))
        }
    }
}
