package com.interviewassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

class AsrContextCorrectorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun loadSeed(): TechnicalVocabularySeedDocument {
        val candidates = listOf(
            File("src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
            File("app/src/main/assets/${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate bundled ${TechnicalVocabularySeedLoader.ASSET_FILE_NAME}")
        return TechnicalVocabularySeedLoader.parseSeedJson(file.readText(StandardCharsets.UTF_8))
    }

    @Test
    fun enhancesMixedLanguageHotwordsAndPreservesRawTranscript() {
        val seedEntries = loadSeed().entries
        val raw = "高并发场景下，瑞迪斯缓存穿透和麦斯扣的 b加树 索引怎么优化？卡夫卡消费组如何保证顺序？"
        val result = AsrContextCorrector.correct(
            rawText = raw,
            contextHints = "Redis MySQL Kafka",
            vocabularyEntries = seedEntries,
        )

        assertEquals(raw, result.rawText)
        assertEquals(
            "高并发场景下，Redis缓存穿透和MySQL的 B+树 索引怎么优化？Kafka消费组如何保证顺序？",
            result.correctedText,
        )
        assertTrue(result.hasChanges)
        assertTrue(result.spans.any { it.original == "瑞迪斯" && it.replacement == "Redis" })
        assertTrue(result.spans.any { it.original == "麦斯扣" && it.replacement == "MySQL" })
        assertTrue(result.spans.any { it.original == "卡夫卡" && it.replacement == "Kafka" })
    }

    @Test
    fun contextDisambiguationUsesConversationHistoryAndProtectsNonTechnicalProse() {
        val seedEntries = loadSeed().entries

        // Travel prose must NEVER rewrite 携程 -> 协程
        val travel = "我昨天在携程订了去上海的机票和酒店。"
        val travelResult = AsrContextCorrector.correct(
            rawText = travel,
            contextHints = "Kotlin Android Coroutines",
            recentConversationContext = "Kotlin 协程调度原理",
            vocabularyEntries = seedEntries,
        )
        assertFalse(travelResult.hasChanges)
        assertEquals(travel, travelResult.correctedText)

        // Technical conversation context disambiguates 携程 -> 协程 and 刀客 -> Docker
        val coroutineQ = "Kotlin 里的携程挂起和线程池调度有什么区别？"
        val coroutineResult = AsrContextCorrector.correct(
            rawText = coroutineQ,
            recentConversationContext = "刚才讲了 Android Kotlin 异步架构",
            vocabularyEntries = seedEntries,
        )
        assertEquals("Kotlin 里的协程挂起和线程池调度有什么区别？", coroutineResult.correctedText)
        assertEquals(coroutineQ, coroutineResult.rawText)

        val dockerQ = "你们线上服务是怎么用刀客镜像做集群部署的？"
        val dockerResult = AsrContextCorrector.correct(
            rawText = dockerQ,
            contextHints = "Docker Kubernetes",
            vocabularyEntries = seedEntries,
        )
        assertEquals("你们线上服务是怎么用Docker镜像做集群部署的？", dockerResult.correctedText)
    }

    @Test
    fun respectsDisabledBuiltInTermsAndDynamicConfirmedCamelCaseSplits() {
        val store = TechnicalVocabularyStore(tempFolder.newFolder())
        val controller = TechnicalVocabularyController(loadSeed(), store, nowProvider = { 1_700_000_000_000L })

        // Dynamic extraction from Resume + JD + Project stays pending until confirmed
        val material = "负责基于 GraphRAG 与 ClickHouse 的向量检索平台，优化 MySQL InnoDB 的 B+树 索引与 Redis Cluster。"
        controller.syncDynamicCandidatesFromMaterials(material)
        val pendingTerms = controller.state.value.pendingCandidates.map { it.term }.toSet()
        assertTrue("GraphRAG" in pendingTerms)
        assertTrue("ClickHouse" in pendingTerms)
        assertTrue("B+树" in pendingTerms)

        // Dismissed candidate stays dismissed across re-syncs
        val clickHouseId = controller.state.value.pendingCandidates.first { it.term == "ClickHouse" }.id
        controller.dismissCandidate(clickHouseId)
        controller.syncDynamicCandidatesFromMaterials("$material 补充说明")
        assertTrue(controller.state.value.pendingCandidates.none { it.term == "ClickHouse" })

        // Confirm GraphRAG -> now spaced ASR split "graph rag" normalizes to "GraphRAG"
        val graphRagId = controller.state.value.pendingCandidates.first { it.term == "GraphRAG" }.id
        assertTrue(controller.confirmCandidate(graphRagId).isSuccess)
        val spacedResult = AsrContextCorrector.correct(
            rawText = "请介绍一下你们项目里的 graph rag 检索链路。",
            vocabularyEntries = controller.state.value.entries,
        )
        assertEquals("请介绍一下你们项目里的 GraphRAG 检索链路。", spacedResult.correctedText)

        // Disabling Redis prevents rewriting 瑞迪斯 or redis -> Redis
        assertTrue(controller.setEntryEnabled("builtin:redis", false).isSuccess)
        val disabledResult = AsrContextCorrector.correct(
            rawText = "请说说瑞迪斯和 redis 缓存策略。",
            contextHints = "Redis",
            vocabularyEntries = controller.state.value.entries,
        )
        assertEquals("请说说瑞迪斯和 redis 缓存策略。", disabledResult.correctedText)
    }

    @Test
    fun correctsOyoFamilyToOauth20OnlyWithExplicitTechnicalContext() {
        val seedEntries = loadSeed().entries
        val positives = listOf(
            "OYO怎么实现？",
            "0Y0授权流程是什么",
            "项目里OY0鉴权怎么做的",
            "0YO 登录回调怎么处理",
            "How does OYO authentication work?",
            "请说明 oyo 的 OAuth 令牌校验流程",
        )
        positives.forEach { raw ->
            val result = AsrContextCorrector.correct(
                rawText = raw,
                contextHints = "OAuth 2.0 Spring Security",
                vocabularyEntries = seedEntries,
            )
            assertEquals("raw text must stay untouched: $raw", raw, result.rawText)
            assertTrue("expected OAuth 2.0 in ${result.correctedText}", result.correctedText.contains("OAuth 2.0"))
            assertTrue(
                "expected OAuth span for $raw",
                result.spans.any {
                    it.replacement == "OAuth 2.0" &&
                        it.reason == AsrCorrectionReason.CONTEXT_DISAMBIGUATION
                },
            )
        }

        val negatives = listOf(
            "OYO酒店怎么订房",
            "OYO怎么订房",
            "0Y0 2.0 版本号有什么变化",
            "固件型号 OY0 怎么升级",
            "We stayed at a nice OYO hotel near the station.",
            "OYO",
        )
        negatives.forEach { raw ->
            val result = AsrContextCorrector.correct(
                rawText = raw,
                contextHints = "OAuth 2.0 鉴权 授权",
                recentConversationContext = "刚才在讨论 OAuth 授权流程",
                vocabularyEntries = seedEntries,
            )
            assertEquals("negative case must keep raw: $raw", raw, result.rawText)
            assertEquals("negative case must not rewrite: $raw", raw, result.correctedText)
            assertFalse(result.correctedText.contains("OAuth 2.0"))
        }
    }

    @Test
    fun correctsAfterPointerToOauth20OnlyInIntegrationContext() {
        val seedEntries = loadSeed().entries
        val positives = mapOf(
            "How to integrate after pointer?" to "How to integrate OAuth 2.0?",
            "How to implement after pointer 2.0 in Spring?" to "How to implement OAuth 2.0 in Spring?",
            "How to configure after pointer 2 for login?" to "How to configure OAuth 2.0 for login?",
            "Please implement after pointer authentication flow" to "Please implement OAuth 2.0 authentication flow",
            "How does auth work with after pointer?" to "How does auth work with OAuth 2.0?",
            "怎么接入 after pointer 2.0？" to "怎么接入 OAuth 2.0？",
            "如何对接 after pointer？" to "如何对接 OAuth 2.0？",
            "怎么做 after pointer 鉴权？" to "怎么做 OAuth 2.0 鉴权？",
        )
        positives.forEach { (raw, expected) ->
            val result = AsrContextCorrector.correct(
                rawText = raw,
                contextHints = "OAuth 2.0 Spring Security",
                vocabularyEntries = seedEntries,
            )
            assertEquals("raw text must stay untouched: $raw", raw, result.rawText)
            assertEquals(expected, result.correctedText)
            assertTrue(
                "expected OAuth 2.0 span for $raw",
                result.spans.any {
                    it.original.startsWith("after pointer", ignoreCase = true) &&
                        it.replacement == "OAuth 2.0" &&
                        it.reason == AsrCorrectionReason.CONTEXT_DISAMBIGUATION
                },
            )
        }

        val negatives = listOf(
            "what happens after pointer dereference in C++",
            "move node after pointer in linked list",
            "How to implement after pointer dereference in C++",
            "How to integrate a node after pointer in a linked list?",
            "How to configure after pointer arithmetic?",
            "Please explain after pointer in C++",
            "After pointer increment, the array address changes.",
            // AI-170 review: generic API/flow must not pass the gate, and UI/system pointer
            // contexts must never be rewritten even with integration verbs nearby.
            "How should the API behave after pointer capture is lost?",
            "How should the flow behave after pointer event is handled?",
            "Please explain after pointer behavior.",
            "We use OAuth 2.0. What happens after pointer here?",
            "How to integrate after pointer capture?",
            "How to implement after pointer lock in the browser?",
            "Please implement after pointer down handling in React.",
            "How to connect after pointer move events?",
            "How to set up after pointer up and pointer down handlers?",
            // AI-170 r2: standalone API/flow without negative words must not pass the gate.
            "How should the API behave after pointer?",
            "Explain the flow after pointer.",
            // AI-170 r2: common pointer operations must be rejected.
            "How should we implement a check after pointer increment?",
            "How to configure a pointer decrement check after pointer?",
            "How to implement after pointer comparison and assignment?",
            "How to integrate after pointer cast in a code review?",
            // AI-170 r2: line break + next-line number must not be swallowed / borrow next-line cue.
            "What happens after pointer\n2 Configure the display",
            "What happens after pointer\n2.0 Configure the display",
        )
        negatives.forEach { raw ->
            val result = AsrContextCorrector.correct(
                rawText = raw,
                contextHints = "OAuth 2.0 Spring Security",
                recentConversationContext = "刚才在讨论 OAuth 授权流程",
                vocabularyEntries = seedEntries,
            )
            assertEquals("negative case must keep raw: $raw", raw, result.rawText)
            assertEquals("negative case must not rewrite: $raw", raw, result.correctedText)
            assertFalse(
                "negative case must not produce an after pointer correction: $raw",
                result.spans.any { it.original.startsWith("after pointer", ignoreCase = true) },
            )
        }
    }

    @Test
    fun correctsSpringGetawayAndAlsoTooOnlyInTechnicalContextAndPreservesRawText() {
        val seedEntries = loadSeed().entries
        val positives = mapOf(
            "Spring Getaway 怎么和 Also Too 结合？" to "Spring Gateway 怎么和 OAuth 2.0 结合？",
            "聊一聊 Spring Getaway" to "聊一聊 Spring Gateway",
            "spring getaway 怎么和 also too 结合" to "Spring Gateway 怎么和 OAuth 2.0 结合",
            "Spring\tGetaway 怎么和 Also\tToo 结合？" to "Spring Gateway 怎么和 OAuth 2.0 结合？",
            "How does Spring Getaway route requests in Spring Cloud?" to "How does Spring Gateway route requests in Spring Cloud?",
            "How to integrate Also Too with Spring?" to "How to integrate OAuth 2.0 with Spring?",
            "请说明 Also Too 鉴权流程" to "请说明 OAuth 2.0 鉴权流程",
            "The login form is also too slow, so integrate Also Too with Spring." to
                "The login form is also too slow, so integrate OAuth 2.0 with Spring.",
            "Can we integrate Also Too directly with Spring?" to
                "Can we integrate OAuth 2.0 directly with Spring?",
            "That is\rAlso Too with Spring?" to "That is\rOAuth 2.0 with Spring?",
        )
        positives.forEach { (raw, expected) ->
            val result = AsrContextCorrector.correct(
                rawText = raw,
                contextHints = "Spring Gateway OAuth 2.0",
                vocabularyEntries = seedEntries,
            )
            assertEquals("raw text must stay untouched: $raw", raw, result.rawText)
            assertEquals(expected, result.correctedText)
            assertTrue("expected changes for $raw", result.hasChanges)
            if (raw.contains("getaway", ignoreCase = true)) {
                assertTrue(
                    "expected Spring Gateway span for $raw",
                    result.spans.any {
                        it.original.replace(Regex("[ \\t]+"), " ").equals("Spring Getaway", ignoreCase = true) &&
                            it.replacement == "Spring Gateway" &&
                            it.reason == AsrCorrectionReason.CONTEXT_DISAMBIGUATION
                    },
                )
            }
            if (raw.contains("also too", ignoreCase = true)) {
                assertTrue(
                    "expected OAuth 2.0 span for $raw",
                    result.spans.any {
                        it.original.replace(Regex("[ \\t]+"), " ").equals("Also Too", ignoreCase = true) &&
                            it.replacement == "OAuth 2.0" &&
                            it.reason == AsrCorrectionReason.CONTEXT_DISAMBIGUATION
                    },
                )
            }
        }

        val negatives = listOf(
            // Travel/holiday/package prose must never rewrite Spring Getaway.
            "We planned a spring getaway to the beach",
            "Our weekend trip was a relaxing spring getaway near the hotel",
            "聊一聊 Spring Getaway 旅游度假行程",
            "Can you explain what comes with our spring getaway package?",
            "This spring getaway deal and spa offer looks great",
            // Ordinary English "also too <adjective>" must never rewrite.
            "He is also too busy to attend",
            "It is also too slow",
            "Spring is also too slow",
            "The login form is also too confusing for new users.",
            "When using Spring, we found the login flow also too confusing for new users.",
            // Line breaks (LF and standalone CR) inside/after either phrase must never match or borrow next-line cues.
            "Spring\nGetaway 怎么和 Also\nToo 结合",
            "聊一聊 Spring\nGetaway",
            "Also Too\rHow do we integrate Spring?",
            "Spring Getaway\rHow do we route requests in Spring Cloud?",
            // Isolated English prose without a technical cue stays untouched.
            "We had a spring getaway last month",
            "He is also too busy to attend",
            "It is also too slow",
        )
        negatives.forEach { raw ->
            val result = AsrContextCorrector.correct(
                rawText = raw,
                contextHints = "Spring Gateway OAuth 2.0 鉴权 授权",
                recentConversationContext = "刚才在讨论 Spring Gateway 和 OAuth 2.0 集成",
                vocabularyEntries = seedEntries,
            )
            assertEquals("negative case must keep raw: $raw", raw, result.rawText)
            assertEquals("negative case must not rewrite: $raw", raw, result.correctedText)
            assertFalse(
                "negative case must not produce Spring Gateway: $raw",
                result.spans.any { it.replacement == "Spring Gateway" },
            )
            assertFalse(
                "negative case must not produce OAuth 2.0: $raw",
                result.spans.any { it.replacement == "OAuth 2.0" },
            )
        }
    }

    @Test
    fun normalizesSpacedJucWithTechnicalContextWithoutTouchingTrueOrJack() {
        val seedEntries = loadSeed().entries
        val raw = "请讲讲 J U C 里的线程池和锁"
        val juc = AsrContextCorrector.correct(
            rawText = raw,
            contextHints = "Java 并发 线程池",
            vocabularyEntries = seedEntries,
        )
        assertEquals(raw, juc.rawText)
        assertTrue("expected JUC in ${juc.correctedText}", juc.correctedText.contains("JUC"))
        assertTrue(juc.spans.any { it.original.equals("J U C", ignoreCase = true) && it.replacement == "JUC" })

        val ordinary = "Is it true that Jack wrote this?"
        val ordinaryResult = AsrContextCorrector.correct(
            rawText = ordinary,
            contextHints = "Java 线程池",
            vocabularyEntries = seedEntries,
        )
        assertEquals(ordinary, ordinaryResult.rawText)
        assertEquals(ordinary, ordinaryResult.correctedText)
        assertFalse(ordinaryResult.correctedText.contains("JUC"))
    }

    @Test
    fun ai170DeviceVariantsGateOnBoundariesSystemNamesAndAuthContext() {
        val seedEntries = loadSeed().entries
        val positives = mapOf(
            "你有用过also 2.0吗？" to "你有用过OAuth 2.0吗？",
            "你用过OS 2.0吗？" to "你用过OAuth 2.0吗？",
            "怎么集成 OS 2.0 做登录？" to "怎么集成 OAuth 2.0 做登录？",
            "你用过OUS 2.0吗？" to "你用过OAuth 2.0吗？",
            "你用过欧斯2.0吗？" to "你用过OAuth 2.0吗？",
            "你用过欧奥斯 二点零吗？" to "你用过OAuth 2.0吗？",
            "你用过奥斯二点零吗？" to "你用过OAuth 2.0吗？",
            "你用过also二点零吗？" to "你用过OAuth 2.0吗？",
            "OAuth 2 是怎么做鉴权的？" to "OAuth 2.0 是怎么做鉴权的？",
            "OSS 2.0 怎么接入鉴权？" to "OAuth 2.0 怎么接入鉴权？",
            "OSS 二点零 怎么集成登录？" to "OAuth 2.0 怎么集成登录？",
            "Spring Gateway怎么和oss2.0结合？" to "Spring Gateway怎么和OAuth 2.0结合？",
            "你用过OSs2.0吗？" to "你用过OAuth 2.0吗？",
            "OSs2.0吗？" to "OAuth 2.0吗？",
            "Oth2.0吗？" to "OAuth 2.0吗？",
            "请介绍一下OSOS2.0的授权流程。" to "请介绍一下OAuth 2.0的授权流程。",
            "How does OOth 2.0 authorization work?" to "How does OAuth 2.0 authorization work?",
            "聊一聊spring get away" to "聊一聊Spring Gateway",
            "什么是spring gate way？" to "什么是Spring Gateway？",
            "Spring gateway 怎么路由请求？" to "Spring Gateway 怎么路由请求？",
        )
        positives.forEach { (raw, expected) ->
            val result = AsrContextCorrector.correct(
                rawText = raw,
                contextHints = "OAuth 2.0 Spring Gateway",
                vocabularyEntries = seedEntries,
            )
            assertEquals("raw must stay verbatim: $raw", raw, result.rawText)
            assertEquals(expected, result.correctedText)
            assertTrue(
                "expected CONTEXT_DISAMBIGUATION span for $raw",
                result.spans.any { it.reason == AsrCorrectionReason.CONTEXT_DISAMBIGUATION },
            )
        }

        val negatives = listOf(
            "鸿蒙 OS 2.0 有什么新特性？",
            "Harmony OS 2.0 release notes",
            "Windows OS 2.0 is not a real release",
            "Android OS 2.0 was ancient",
            "Chrome OS 2.0 update",
            "Mac OS 2.0 history",
            "i OS 2.0 legacy",
            "这个 OS 2.0 的内核调度怎么做的？",
            "OS 2.0 操作系统有什么新特性？",
            "What is new in OS 2.0 kernel?",
            "OS 2.0 系统更新了什么？",
            "升级到 OS 2.0 后耗电怎么办？",
            "OS 2.0 有什么新特性？",
            "What is new in OS 2.0?",
            "OS2.0 内核升级了什么？",
            "HarmonyOS 2.0",
            "iOS 2.0",
            "macOS 2.0",
            "Web 2.0 是什么？",
            "你用过oss吗？",
            "阿里云 OSS 怎么做分片上传？",
            "阿里云 OSS 2.0 怎么做分片上传？",
            "阿里云 OSS 2.0 对象存储 bucket 分片上传怎么配置？",
            "How do you use OSS 2.0 for object storage?",
            "How do you configure OSS 2.0 for cloud storage?",
            "OSS 2.0 blob storage upload guide",
            "Does OSS 2.0 support multipart upload?",
            "How does Aliyun OSS 2.0 work?",
            "Alibaba Cloud OSS 2.0 setup",
            "OSS 2.0 storage bucket configuration",
            "How to use OSS 2.0 SDK?",
            "How to use OSS2.0 SDK?",
            "OSS\n2.0 怎么结合？",
            "Oth\r2.0 吗？",
            "OS\n2.0 有什么变化",
            "also\r2.0 是什么",
            "OAuth 2.0 是怎么做鉴权的？",
            "OAuth 2.1 有什么变化？",
            "OAuth 和 二是怎么做鉴权的？",
            "Spring\nGetaway 怎么路由？",
            "spring gate\nway 怎么路由？",
        )
        negatives.forEach { raw ->
            val result = AsrContextCorrector.correct(
                rawText = raw,
                contextHints = "OAuth 2.0 Spring Gateway 鉴权 授权 集成 接入",
                recentConversationContext = "刚才在讨论 OAuth 2.0 鉴权流程",
                vocabularyEntries = seedEntries,
            )
            assertEquals("negative raw must stay verbatim: $raw", raw, result.rawText)
            assertEquals("negative must stay unchanged: $raw", raw, result.correctedText)
            assertTrue("negative must not emit spans: $raw -> ${result.spans}", result.spans.isEmpty())
        }
    }
}
