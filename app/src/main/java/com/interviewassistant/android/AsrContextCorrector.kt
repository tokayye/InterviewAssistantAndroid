package com.interviewassistant.android

import java.util.Locale
import kotlin.math.abs

internal enum class AsrCorrectionReason(val key: String) {
    VOCABULARY_CANONICAL("vocabulary_canonical"),
    VOCABULARY_CONFIRMED_ALIAS("vocabulary_confirmed_alias"),
    MIXED_HOTWORD("mixed_hotword"),
    CONTEXT_DISAMBIGUATION("context_disambiguation"),
}

internal data class AsrCorrectionSpan(
    val original: String,
    val replacement: String,
    val startIndex: Int,
    val endIndex: Int,
    val reason: AsrCorrectionReason,
    val evidence: List<String> = emptyList(),
)

internal data class AsrCorrectionResult(
    val rawText: String,
    val correctedText: String,
    val spans: List<AsrCorrectionSpan> = emptyList(),
) {
    val hasChanges: Boolean get() = spans.isNotEmpty() && correctedText != rawText
}

/**
 * Local, deterministic mixed-language hotword enhancer and context-aware ASR corrector (ASR-01 / ASR-03).
 *
 * Guarantees:
 * - Always preserves [rawText] verbatim in [AsrCorrectionResult.rawText].
 * - Never calls LLMs or paid APIs, and never mutates model state.
 * - Respects disabled built-in terms and never uses unconfirmed candidates.
 * - Strictly gates homophones and ambiguous Chinese/English confusions by technical cues and context.
 */
internal object AsrContextCorrector {
    private val sentenceDelimiters = charArrayOf('。', '.', '!', '?', '！', '？', ';', '；', '\n', '\r')

    private val sentenceTechnicalCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(" +
            "数据库|数据表|表结构|分区|分表|分库|建表|表空间|存储过程|触发器|视图|执行计划|联合索引|聚集索引|回表|死锁|读写分离|主备|" +
            "索引|慢查询|查询|事务|隔离级别|锁机制|主从|分库分表|持久层|持久化|缓存|穿透|击穿|雪崩|淘汰策略|" +
            "微服务|分布式|高并发|并发|多线程|线程池|协程|异步|挂起|调度|回调|消息队列|消费组|注册中心|配置中心|网关|熔断|限流|负载均衡|" +
            "容器|集群|镜像|调度|编排|部署|节点|接口|协议|握手|序列化|反序列化|鉴权|令牌|源码|注解|依赖注入|编译器|" +
            "内存安全|内存泄漏|所有权|垃圾回收|虚拟机|架构|框架|组件|后端|前端|移动端|客户端|服务端|排查|报错|性能|优化|延迟|吞吐|" +
            "向量|大模型|微调|推理|分词|召回|重排|检索|链路|引擎|管道|日志|监控|压测|容灾|高可用|扩容|降级|智能体|语音识别|转写|热词|词库|区别|差异|不同|对比|原理|底层|实现|问题|设计|方案|" +
            "database|partition|sharding|replica|table|schema|query|index|transaction|cache|concurrency|coroutine|goroutine|microservice|cluster|container|" +
            "framework|compiler|memory|orm|dao|crud|api|sdk|jvm|k8s|sql|http|https|grpc|json|protobuf|backend|frontend|android|kotlin|java|redis|mysql|jwt|spring|oracle|postgresql|postgres|" +
            "oauth|oauth2|oidc|sso|saml|token|login|redirect|callback|authorization|authentication" +
            ")(?![A-Za-z0-9_])",
    )

    /**
     * Explicit authentication/authorization cues for the conservative OYO/0Y0 -> OAuth 2.0 rule.
     * Only same-sentence (or explicit conversation-context + tech cue) matches are rewritten;
     * travel/hotel/version-number prose is rejected by [oyoNegativeCue] first.
     */
    private val oauthContextCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(" +
            "鉴权|认证|授权|令牌|登录|单点登录|回调|重定向|权限|网关|" +
            "怎么实现|如何实现|实现|原理|流程|" +
            "oauth|oauth2|oauth\\s*2\\.0|oidc|sso|saml|jwt|token|spring\\s*security|openid|bearer|" +
            "authentication|authorization|authorize|login|logout|redirect|callback|grant|scope|permission" +
            ")(?![A-Za-z0-9_])",
    )

    private val oyoNegativeCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(?:hotel|resort|booking|version|firmware)(?![A-Za-z0-9_])|酒店|订房|预订|客房|旅游|出行|机票|版本号|固件|型号",
    )

    /**
     * AI-170: "OAuth 2.0" is occasionally transcribed as "after pointer" in mixed zh/en
     * technical interviews. This cue is deliberately narrow: it must appear in the same
     * sentence as the mis-transcription and either describe integration work
     * (integrate/implement/configure/setup/connect/接入/集成/对接) or explicit auth semantics
     * (auth/login/token/sso/oidc/鉴权/授权/认证/登录). Generic words such as API/flow no
     * longer pass the gate on their own.
     */
    private val oauthIntegrationCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(" +
            "integrat(?:e|es|ed|ing|ion)|implement(?:s|ed|ing|ation)?|configure(?:s|d|ing)?|configuration|" +
            "setup|set\\s+up|connect(?:s|ed|ing|ion)?|" +
            "auth|authentication|authorization|authorize|login|sign[- ]?in|token|sso|oidc|jwt|oauth|oauth2|" +
            "鉴权|授权|认证|登录|令牌|单点登录|接入|集成|对接" +
            ")(?![A-Za-z0-9_])",
    )

    /**
     * AI-170 hotword polish: "Spring Gateway" is occasionally transcribed as "Spring Getaway".
     * Same-sentence technical cue required; travel/holiday prose is rejected first so
     * "planned a spring getaway to the beach" is never rewritten.
     */
    private val springGatewayCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(" +
            "gateway|gateways|spring\\s+cloud|spring\\s+boot|spring\\s+security|microservices?|nginx|zuul|routing|route|proxy|" +
            "load\\s+balanc\\w*|backend|architecture|framework|auth|authentication|authorization|" +
            "网关|微服务|路由|转发|代理|负载均衡|架构|框架|后端|服务|接口|认证|鉴权|授权|结合|接入|集成|对接|" +
            "怎么|如何|什么|为什么|区别|原理|面试|聊一聊|聊聊|讲一讲|讲讲|说说|介绍" +
            ")(?![A-Za-z0-9_])",
    )

    private val springGetawayNegativeCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(?:" +
            "vacation|vacations|trip|trips|beach|beaches|hotel|hotels|holiday|holidays|weekend|weekends|" +
            "travel|travels|traveling|travelling|planned|plan|plans|" +
            "package|packages|deal|deals|offer|offers|resort|resorts|spa|spas|itinerary|itineraries|booking|bookings|sale|sales" +
            ")(?![A-Za-z0-9_])|旅游|度假|春游|周末|假期|酒店|旅行|行程|出游|景点|套餐|特惠",
    )

    /**
     * AI-170 hotword polish: "OAuth 2.0" is occasionally transcribed as "Also Too" in mixed
     * zh/en integration questions. Strictly same-sentence gated on integration/auth/framework
     * cues, with a per-match local guard so ordinary English such as "is also too busy/slow/
     * confusing" is skipped without vetoing another genuine "Also Too" in the same sentence.
     */
    private val alsoTooCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(" +
            "spring|spring\\s+boot|spring\\s+cloud|spring\\s+security|gateway|zuul|" +
            "oauth|oauth2|oauth\\s*2\\.0|oidc|sso|saml|jwt|token|tokens|login|logout|sign[- ]?in|" +
            "auth|authentication|authorization|authorize|integrat(?:e|es|ed|ing|ion)|" +
            "结合|接入|集成|对接|鉴权|授权|登录|认证|单点登录|令牌|网关" +
            ")(?![A-Za-z0-9_])",
    )

    /** Copula/auxiliary/adverb immediately before a single "also too" match (e.g. "is also too ..."). */
    private val alsoTooCopulaOrAdverbBefore = Regex(
        "(?i)(?<![A-Za-z0-9_])(?:" +
            "is|was|are|were|be|been|being|am|seems?|feels?|becomes?|gets?|looks?|sounds?|" +
            "has|have|had|do|does|did|can|could|will|would|should|may|might|must|" +
            "very|really|quite|so|still|just|always|never" +
            ")[ \\t]*$",
    )

    /**
     * Explicit integration/auth verb or preposition before a single "also too" match, marking it
     * as a technical object (e.g. "integrate Also Too directly with Spring", "with Also Too").
     * When present, a following modifier/adverb such as "directly" must not skip the match.
     */
    private val alsoTooTechnicalObjectBefore = Regex(
        "(?i)(?<![A-Za-z0-9_])(?:" +
            "integrat(?:e|es|ed|ing|ion)|implement(?:s|ed|ing|ation)?|configure(?:s|d|ing)?|connect(?:s|ed|ing|ion)?|" +
            "use|uses|used|using|with|via|enable(?:s|d)?|add|adds|added|adopt(?:s|ed)?|deploy(?:s|ed|ing)?|" +
            "接入|集成|结合|对接|鉴权|授权|认证|登录|和|与" +
            ")[ \\t]*\\z",
    )

    private val alsoTooFollowingWord = Regex("^[ \\t]+([A-Za-z][A-Za-z'-]*)(?![A-Za-z0-9_])")

    private val alsoTooFollowingFunctionWord = setOf(
        "with", "in", "on", "for", "to", "of", "by", "from", "into", "onto", "via", "using", "use",
        "and", "or", "as", "at", "when", "if", "while", "that", "which", "who", "what", "how", "why", "where",
        "the", "a", "an", "this", "these", "those", "is", "are", "was", "were", "be", "been", "being",
        "can", "could", "will", "would", "should", "may", "might", "must", "do", "does", "did",
        "has", "have", "had", "not", "no", "yes", "then", "than", "but", "also", "too", "very",
        "really", "just", "still", "always", "never", "again", "here", "there", "now", "please",
    )

    /**
     * AI-170: system/product names that may legitimately precede an "OS 2.0"/"OS2.0"
     * version string ("HarmonyOS 2.0", "鸿蒙 OS 2.0", "Windows OS 2.0", "macOS 2.0", ...).
     * A preceding ASCII letter is already blocked by the word-boundary lookbehind; this
     * guard covers spaced/Chinese system names such as "鸿蒙 OS 2.0".
     */
    private val systemNameBeforeVersionCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(?:" +
            "harmony(?:os)?|鸿蒙|华为|windows|android|chrome(?:os)?|mac(?:os)?|ios|i|linux|unix|ubuntu|web|os" +
            ")(?![A-Za-z0-9_])[ \\t]*$",
    )

    /**
     * AI-170: operating-system semantics that must never be rewritten when the candidate is
     * "OS" + version. Covers both Chinese and English OS/kernel/update prose so generic
     * "OS 2.0"/"OS2.0" release or system questions stay untouched.
     */
    private val osVersionNegativeCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(" +
            "操作系统|operating[ \\t]+system|内核|kernel|调度|进程|线程|文件系统|驱动|固件|刷机|系统更新|升级|" +
            "桌面|手机系统|车载系统|发行版|bootloader|rom|耗电|发热|流畅度" +
            ")(?![A-Za-z0-9_])",
    )

    /**
     * AI-170: object-storage semantics that must keep "OSS 2.0"/"oss2.0" untouched
     * (e.g. Alibaba Cloud OSS object storage version questions).
     */
    private val objectStorageNegativeCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(" +
            "阿里云|对象存储|云存储|存储桶|buckets?|分片|上传|下载|七牛|cos|s3|minio|cdn|" +
            "object[ \\t]+storage|cloud[ \\t]+storage|blob[ \\t]+storage|multipart[ \\t]+upload|" +
            "aliyun|alibaba[ \\t]+cloud|storage[ \\t]+bucket|oss(?:[ \\t]+(?:2\\.0|二点零))?[ \\t]+sdk" +
            ")(?![A-Za-z0-9_])",
    )

    /**
     * AI-170: explicit auth/integration/backend usage cues required for spaced "OS 2.0"/
     * "OS 二点零" so plain OS version questions are not rewritten to "OAuth 2.0".
     */
    private val osAuthContextCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(" +
            "用过|使用|集成|接入|对接|鉴权|授权|登录|认证|单点|令牌|接口|后端|微服务|怎么实现|如何实现|原理|" +
            "token|tokens|auth|authentication|authorization|authorize|sso|oidc|jwt|spring|gateway|backend|microservices?" +
            ")(?![A-Za-z0-9_])",
    )

    /** AI-170: recent-conversation OAuth cue used only for the no-"2.0" "osso" recovery. */
    private val recentOAuthConversationCue = Regex("(?i)oauth")

    private val pointerContextNegativeCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(" +
            "c\\+\\+|cpp|c\\s+language|dereferenc\\w*|linked[ -]+list|linkedlist|" +
            "node|nodes|struct|structs|malloc|calloc|realloc|free|null|nullptr|" +
            "address|addresses|iterator|iterators|array|arrays|memory|stack|heap|" +
            "tree|trees|head|tail|next|prev|previous|swap|traverse|traversal|" +
            "arithmetic|offset|offsets|raw[ -]+pointer|smart[ -]+pointer|pointer[ -]+to|pointer[ -]+type|" +
            "pointer[ -]?(?:capture|events?|lock|down|up|mov(?:e|es|ing|ement)|enter|leave|over|out|cancel|rawupdate|position|coords?|coordinates?)|" +
            "pointer[ -]+(?:increment|decrement|arithmetic|offsets?|comparison|assignment|cast|conversion|aliasing|advance|shift|deref(?:erence|erencing|erenced)?)|" +
            "setpointercapture|releasepointercapture|pointer-events" +
            ")(?![A-Za-z0-9_])",
    )

    private val databaseContextCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(" +
            "数据库|数据表|表结构|分区|分表|分库|建表|表空间|索引|慢查询|查询|事务|隔离级别|锁机制|主从|分库分表|存储过程|执行计划|联合索引|聚集索引|回表|死锁|读写分离|主备|持久层|mvcc|wal|" +
            "database|partition|sharding|table|schema|query|index|transaction|sql|mysql|oracle|postgresql|postgres|pgvector|innodb|binlog" +
            ")(?![A-Za-z0-9_])",
    )

    private val travelNegativeCue = Regex("机票|酒店|旅游|出行|携程网|订票|度假|景点|火车票")
    private val nonTechNameOrMediaNegativeCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(?:movie|film|book|novel|whiteboard|drawing|draw|photo|picture|friends|pg-?13|p&g|mr\\.|mrs\\.|ms\\.|dr\\.|park|stadium|hotel|restaurant)(?![A-Za-z0-9_])|电影|续集|小说|朋友圈|画一个|画圆|照片|餐厅|公园",
    )

    private val coroutineContextCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(?:kotlin|android|coroutine|coroutines|suspend|flow|stateflow|async|并发|异步|线程|挂起|调度|协程|主线程|io线程)(?![A-Za-z0-9_])",
    )

    private val dockerContextCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(?:docker|容器|镜像|kubernetes|k8s|部署|编排|dockerfile|pod|集群)(?![A-Za-z0-9_])",
    )

    private val legacyStrictProximityCue = Regex(
        "(?i)(?<![A-Za-z0-9_])(?:redis|jwt|spring[ -]?boot|sql|database|数据库|查询|区别|差异|不同|对比|索引|缓存|事务|排查|架构|问题)(?![A-Za-z0-9_])",
    )

    private data class MixedRule(
        val pattern: Regex,
        val canonical: String,
        val domainHintPattern: Regex,
        val reason: AsrCorrectionReason,
        val requireBothDomainAndNearbyCue: Boolean = false,
        val requireDomainAndSentenceCue: Regex? = null,
        val requireContextCue: Regex? = null,
        val requireSameSentenceCue: Regex? = null,
        val negativeSentenceCue: Regex? = null,
        val allowWithoutContextIfTechCueInSentence: Boolean = false,
        val skipEnglishDeterminerGuard: Boolean = false,
        val skipOrdinaryEnglishAlsoToo: Boolean = false,
        /** AI-170: always apply after code/negative guards (no context/cue gate needed). */
        val unconditional: Boolean = false,
        /** AI-170: skip when the match is immediately preceded by a system/product name (e.g. 鸿蒙 OS 2.0). */
        val skipWhenSystemNameBefore: Boolean = false,
        /** AI-170: apply only when recent conversation context explicitly mentions the required cue. */
        val requireRecentConversationCue: Regex? = null,
        /** AI-170: append one space before a following letter/digit (e.g. "OAuth 二" -> "OAuth 2.0 是"). */
        val appendTrailingSpaceBeforeWord: Boolean = false,
    )

    private val mixedRules: List<MixedRule> = listOf(
        // Strict legacy English homophones (must keep negative tests safe!)
        MixedRule(
            pattern = boundaryRegex("my[ -]+circlecle|my[ -]+circle|my[ -]+sequel|my[ -]+sql"),
            canonical = "MySQL",
            domainHintPattern = boundaryRegex("mysql"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            requireBothDomainAndNearbyCue = true,
        ),
        MixedRule(
            pattern = boundaryRegex("radis|read[ -]?this"),
            canonical = "Redis",
            domainHintPattern = boundaryRegex("redis"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            requireBothDomainAndNearbyCue = true,
        ),
        MixedRule(
            pattern = boundaryRegex("spring[ -]?bot|springboot|spring[ -]?boot"),
            canonical = "Spring Boot",
            domainHintPattern = boundaryRegex("spring[ -]?boot"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            requireBothDomainAndNearbyCue = true,
        ),
        // High-precision Chinese transliterations & mixed-language ASR errors
        MixedRule(
            pattern = Regex("麦斯扣|迈思扣|买思扣"),
            canonical = "MySQL",
            domainHintPattern = boundaryRegex("mysql|数据库|innodb"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("瑞迪斯|雷迪斯|瑞第斯"),
            canonical = "Redis",
            domainHintPattern = boundaryRegex("redis|缓存"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("库伯尼提斯|酷伯尼提斯|(?<![A-Za-z0-9_])k\\s*(?:eight|8)\\s*s(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE),
            canonical = "Kubernetes",
            domainHintPattern = boundaryRegex("kubernetes|k8s|容器|集群"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("卡夫卡"),
            canonical = "Kafka",
            domainHintPattern = boundaryRegex("kafka|消息队列|消费组|broker"),
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("恩金克斯|安金克斯"),
            canonical = "Nginx",
            domainHintPattern = boundaryRegex("nginx|网关|反向代理|负载均衡"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("麦巴提斯"),
            canonical = "MyBatis",
            domainHintPattern = boundaryRegex("mybatis|持久层|orm"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("内蒂"),
            canonical = "Netty",
            domainHintPattern = boundaryRegex("netty|nio|网络框架"),
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("达博"),
            canonical = "Dubbo",
            domainHintPattern = boundaryRegex("dubbo|rpc|微服务"),
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("纳科斯"),
            canonical = "Nacos",
            domainHintPattern = boundaryRegex("nacos|注册中心|配置中心"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("米尔维斯"),
            canonical = "Milvus",
            domainHintPattern = boundaryRegex("milvus|向量|rag"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("浪链"),
            canonical = "LangChain",
            domainHintPattern = boundaryRegex("langchain|rag|llm|agent"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("派托奇|(?<![A-Za-z0-9_])py[ -]+torch(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE),
            canonical = "PyTorch",
            domainHintPattern = boundaryRegex("pytorch|大模型|微调|推理"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("克里克豪斯|(?<![A-Za-z0-9_])click[ -]+house(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE),
            canonical = "ClickHouse",
            domainHintPattern = boundaryRegex("clickhouse|olap|数据库"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex(
                "波斯特格雷斯|(?<![A-Za-z0-9_])(?:post[ -]+gres(?:ql)?|post[ -]+gress|postgre[ -]+sql|post[ -]+sql|post[ -]+sequel|post[ -]+circle(?:cle)?|pg[ -]+sql|pg[ -]+sequel|pg[ -]+circle)(?![A-Za-z0-9_])",
                RegexOption.IGNORE_CASE,
            ),
            canonical = "PostgreSQL",
            domainHintPattern = boundaryRegex("postgresql|postgres|pgvector|pgsql"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            requireContextCue = databaseContextCue,
            negativeSentenceCue = nonTechNameOrMediaNegativeCue,
        ),
        // Context-strict database ASR misrecognitions (NEVER globally forced without domain context):
        // e.g. "circlecle数据库..." -> Oracle ONLY when Oracle is grounded in context/vocab + DB cue in sentence.
        MixedRule(
            pattern = Regex("(?i)(?<![A-Za-z0-9_])(?<!my )(?<!my-)circlecle(?![A-Za-z0-9_])"),
            canonical = "Oracle",
            domainHintPattern = boundaryRegex("oracle|pl/sql|甲骨文"),
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            requireDomainAndSentenceCue = databaseContextCue,
            negativeSentenceCue = nonTechNameOrMediaNegativeCue,
        ),
        // High-precision Oracle phonetic/spaced misspellings strictly gated by database context.
        MixedRule(
            pattern = Regex("奥拉科|奥拉克尔|(?<![A-Za-z0-9_])(?:ora[ -]+cle|oricle|oracal|oracl|oracel)(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE),
            canonical = "Oracle",
            domainHintPattern = boundaryRegex("oracle|pl/sql|数据库"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            requireContextCue = databaseContextCue,
            negativeSentenceCue = nonTechNameOrMediaNegativeCue,
        ),
        // e.g. "在PGCl上使用分区的功能吗" -> PostgreSQL ONLY when PostgreSQL/PGSQL is grounded in context/vocab + DB cue.
        MixedRule(
            pattern = boundaryRegex("pg[ -]?cl"),
            canonical = "PostgreSQL",
            domainHintPattern = boundaryRegex("postgresql|postgres|pgsql"),
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            requireDomainAndSentenceCue = databaseContextCue,
            negativeSentenceCue = nonTechNameOrMediaNegativeCue,
        ),
        MixedRule(
            pattern = boundaryRegex("pg[ -]+vector"),
            canonical = "pgvector",
            domainHintPattern = boundaryRegex("pgvector|postgresql|向量"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("spring[ -]+m[ -]?v[ -]?c"),
            canonical = "Spring MVC",
            domainHintPattern = boundaryRegex("spring[ -]?mvc|spring|微服务|后端"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("kuber[ -]+netes"),
            canonical = "Kubernetes",
            domainHintPattern = boundaryRegex("kubernetes|k8s|容器|集群"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("docker[ -]+file"),
            canonical = "Dockerfile",
            domainHintPattern = boundaryRegex("dockerfile|docker|容器|镜像"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("fast[ -]+api"),
            canonical = "FastAPI",
            domainHintPattern = boundaryRegex("fastapi|python|api|接口"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("open[ -]+ai"),
            canonical = "OpenAI",
            domainHintPattern = boundaryRegex("openai|llm|大模型|gpt"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("芒果\\s*db|蒙戈\\s*db|(?<![A-Za-z0-9_])mongo[ -]+db(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE),
            canonical = "MongoDB",
            domainHintPattern = boundaryRegex("mongodb|nosql|数据库"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("兔子\\s*mq|(?<![A-Za-z0-9_])rabbit[ -]+mq(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE),
            canonical = "RabbitMQ",
            domainHintPattern = boundaryRegex("rabbitmq|消息队列|mq"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("火箭\\s*mq|(?<![A-Za-z0-9_])rocket[ -]+mq(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE),
            canonical = "RocketMQ",
            domainHintPattern = boundaryRegex("rocketmq|消息队列|mq"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("spring[ -]?cloud|springcloud"),
            canonical = "Spring Cloud",
            domainHintPattern = boundaryRegex("spring[ -]?cloud|微服务"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("elastic[ -]+search"),
            canonical = "Elasticsearch",
            domainHintPattern = boundaryRegex("elasticsearch|es|索引|检索"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("zoo[ -]+keeper"),
            canonical = "ZooKeeper",
            domainHintPattern = boundaryRegex("zookeeper|分布式|注册中心"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("proto[ -]+buff?"),
            canonical = "Protobuf",
            domainHintPattern = boundaryRegex("protobuf|grpc|序列化"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("web[ -]+socket"),
            canonical = "WebSocket",
            domainHintPattern = boundaryRegex("websocket|协议|长连接"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("graph[ -]+q\\s*l"),
            canonical = "GraphQL",
            domainHintPattern = boundaryRegex("graphql|api|接口"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("g[ -]+r\\s*p\\s*c"),
            canonical = "gRPC",
            domainHintPattern = boundaryRegex("grpc|rpc|微服务"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("o[ -]+auth"),
            canonical = "OAuth",
            domainHintPattern = boundaryRegex("oauth|鉴权|令牌"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        // AI-170: ASR often transcribes "OAuth 2.0" as "OYO"/"0Y0"/"OY0"/"0YO".
        // Context-gated: only rewrite with explicit auth/technical cues, never hotel/travel/version prose.
        MixedRule(
            pattern = boundaryRegex("oyo|0y0|oy0|0yo"),
            canonical = "OAuth 2.0",
            domainHintPattern = oauthContextCue,
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            requireContextCue = oauthContextCue,
            negativeSentenceCue = oyoNegativeCue,
            skipEnglishDeterminerGuard = true,
        ),
        // AI-170: Doubao ASR sometimes transcribes "OAuth 2.0" as "after pointer" /
        // "after pointer 2.0" / "after pointer 2" in mixed zh/en integration questions. Only
        // rewrite when the same sentence contains an integration/auth cue (including Chinese
        // 接入/集成/对接/鉴权/认证/授权/登录) and no C++/pointer/UI-pointer context.
        MixedRule(
            // Horizontal whitespace only between "after pointer" and an optional "2"/"2.0" suffix,
            // so a line break + next-line number (e.g. "after pointer\n2 Configure ...") is never swallowed.
            pattern = boundaryRegex("after[ -]+pointer(?:[ \\t]*2(?:\\.0)?)?"),
            canonical = "OAuth 2.0",
            domainHintPattern = oauthIntegrationCue,
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            requireSameSentenceCue = oauthIntegrationCue,
            negativeSentenceCue = pointerContextNegativeCue,
            skipEnglishDeterminerGuard = true,
        ),
        // AI-170 hotword polish: "Spring Getaway" / "Spring Get Away" / "Spring Gate Way" /
        // lowercase "Spring gateway" -> "Spring Gateway" (case-insensitive, horizontal whitespace
        // only between words, same-sentence technical cue required, travel prose rejected).
        MixedRule(
            pattern = boundaryRegex("spring[ \\t]+(?:getaway|get[ \\t]+away|gate[ \\t]+way|gateway)"),
            canonical = "Spring Gateway",
            domainHintPattern = springGatewayCue,
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            requireSameSentenceCue = springGatewayCue,
            negativeSentenceCue = springGetawayNegativeCue,
            skipEnglishDeterminerGuard = true,
        ),
        // AI-170 hotword polish: "Also Too" -> "OAuth 2.0" (case-insensitive, horizontal whitespace
        // only between words, same-sentence integration/auth/framework cue required, ordinary
        // English "also too <adjective>" rejected).
        MixedRule(
            pattern = boundaryRegex("also[ \\t]+too"),
            canonical = "OAuth 2.0",
            domainHintPattern = alsoTooCue,
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            requireSameSentenceCue = alsoTooCue,
            skipEnglishDeterminerGuard = true,
            skipOrdinaryEnglishAlsoToo = true,
        ),
        // AI-170 device corpus: "OAuth 二" / "OAuth 2" (only when "二"/"2" immediately follows
        // "OAuth" and is not already "2.0") -> "OAuth 2.0".
        MixedRule(
            pattern = Regex("(?i)(?<![A-Za-z0-9_])oauth[ \\t]*(?:二|2)(?![0-9.])"),
            canonical = "OAuth 2.0",
            domainHintPattern = boundaryRegex("oauth|鉴权|认证|授权"),
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            unconditional = true,
            appendTrailingSpaceBeforeWord = true,
            skipEnglishDeterminerGuard = true,
        ),
        // AI-170 device corpus: "also / OUS / Oth / OOth / OSOS / 欧斯 / 欧奥斯 / 奥斯" + optional
        // horizontal whitespace + "2.0"/"二点零" -> "OAuth 2.0". Word-boundary anchored and never
        // fired when preceded by a system/product name (Harmony/鸿蒙/Windows/Android/Chrome/Mac/i/...).
        MixedRule(
            pattern = Regex(
                "(?i)(?<![A-Za-z0-9_])(?:also|ous|oth|ooth|osos|欧奥斯|欧斯|奥斯)[ \\t]*(?:2\\.0|二点零)(?![A-Za-z0-9_])",
            ),
            canonical = "OAuth 2.0",
            domainHintPattern = boundaryRegex("oauth|鉴权|认证|授权"),
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            unconditional = true,
            skipWhenSystemNameBefore = true,
            skipEnglishDeterminerGuard = true,
        ),
        // AI-170 device corpus: compact "OS2.0"/"OS二点零" (no space) stays recoverable when no
        // system/product name precedes it and the sentence has no operating-system semantics.
        MixedRule(
            pattern = Regex(
                "(?i)(?<![A-Za-z0-9_])os(?:2\\.0|二点零)(?![A-Za-z0-9_])",
            ),
            canonical = "OAuth 2.0",
            domainHintPattern = boundaryRegex("oauth|鉴权|认证|授权"),
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            unconditional = true,
            skipWhenSystemNameBefore = true,
            negativeSentenceCue = osVersionNegativeCue,
            skipEnglishDeterminerGuard = true,
        ),
        // AI-170 device corpus: spaced "OS 2.0"/"OS 二点零" is ambiguous with operating-system
        // versions, so require no OS semantics and an explicit same-sentence auth/integration/
        // backend usage cue; plain OS version questions stay untouched.
        MixedRule(
            pattern = Regex(
                "(?i)(?<![A-Za-z0-9_])os[ \\t]+(?:2\\.0|二点零)(?![A-Za-z0-9_])",
            ),
            canonical = "OAuth 2.0",
            domainHintPattern = osAuthContextCue,
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            requireSameSentenceCue = osAuthContextCue,
            negativeSentenceCue = osVersionNegativeCue,
            skipWhenSystemNameBefore = true,
            skipEnglishDeterminerGuard = true,
        ),
        // AI-170 device corpus: "OSS 2.0"/"OSS 二点零" is recovered when the same sentence has no
        // object-storage semantics and no system/product name precedes it; standalone OSS and
        // Alibaba Cloud OSS/object-storage prose (bucket/分片/上传/下载/...) stay untouched.
        MixedRule(
            pattern = Regex("(?i)(?<![A-Za-z0-9_])oss[ \\t]*(?:2\\.0|二点零)(?![A-Za-z0-9_])"),
            canonical = "OAuth 2.0",
            domainHintPattern = boundaryRegex("oauth|鉴权|认证|授权"),
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            unconditional = true,
            negativeSentenceCue = objectStorageNegativeCue,
            skipWhenSystemNameBefore = true,
            skipEnglishDeterminerGuard = true,
        ),
        // AI-170 device corpus: bare "osso" (without "2.0") is left untouched by default; it is
        // recovered only when the recent conversation context explicitly mentions OAuth.
        MixedRule(
            pattern = Regex("(?i)(?<![A-Za-z0-9_])osso(?![A-Za-z0-9_])"),
            canonical = "OAuth 2.0",
            domainHintPattern = recentOAuthConversationCue,
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            unconditional = true,
            requireRecentConversationCue = recentOAuthConversationCue,
            skipEnglishDeterminerGuard = true,
        ),
        MixedRule(
            pattern = boundaryRegex("rest[ -]+full?"),
            canonical = "RESTful",
            domainHintPattern = boundaryRegex("restful|rest|api|接口"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("type[ -]+script"),
            canonical = "TypeScript",
            domainHintPattern = boundaryRegex("typescript|前端|react|vue"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("java[ -]+script"),
            canonical = "JavaScript",
            domainHintPattern = boundaryRegex("javascript|前端|node"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("next[ -]+js"),
            canonical = "Next.js",
            domainHintPattern = boundaryRegex("next\\.js|react|前端"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("node[ -]+js"),
            canonical = "Node.js",
            domainHintPattern = boundaryRegex("node\\.js|后端|前端"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("vue[ -]+js"),
            canonical = "Vue.js",
            domainHintPattern = boundaryRegex("vue\\.js|vue|前端"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("inno[ -]+db"),
            canonical = "InnoDB",
            domainHintPattern = boundaryRegex("innodb|mysql|索引|事务"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("bin[ -]+log"),
            canonical = "Binlog",
            domainHintPattern = boundaryRegex("binlog|mysql|主从|日志"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("redo[ -]+log"),
            canonical = "Redo Log",
            domainHintPattern = boundaryRegex("redo|innodb|mysql|事务"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("undo[ -]+log"),
            canonical = "Undo Log",
            domainHintPattern = boundaryRegex("undo|mvcc|innodb|mysql|事务"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("(?<![A-Za-z0-9_])b(?:加|\\s+plus\\s+)(?:树|tree)(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE),
            canonical = "B+树",
            domainHintPattern = boundaryRegex("mysql|innodb|索引|b\\+树"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = Regex("(?<![A-Za-z0-9_])c(?:加加|\\s+plus\\s+plus)(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE),
            canonical = "C++",
            domainHintPattern = boundaryRegex("c\\+\\+|cpp|编译器|内存"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("c\\s+i\\s+c\\s+d|ci\\s+cd"),
            canonical = "CI/CD",
            domainHintPattern = boundaryRegex("ci/cd|docker|部署|流水线"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("j\\s+u\\s+c"),
            canonical = "JUC",
            domainHintPattern = boundaryRegex("juc|java|并发|锁|线程池"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("m\\s+v\\s+c\\s+c"),
            canonical = "MVCC",
            domainHintPattern = boundaryRegex("mvcc|mysql|事务|隔离级别"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("a\\s+q\\s+s"),
            canonical = "AQS",
            domainHintPattern = boundaryRegex("aqs|java|juc|锁"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("j\\s+v\\s+m"),
            canonical = "JVM",
            domainHintPattern = boundaryRegex("jvm|java|gc|垃圾回收|内存"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("q\\s+p\\s+s"),
            canonical = "QPS",
            domainHintPattern = boundaryRegex("qps|并发|吞吐|压测|延迟"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("o\\s+o\\s+m"),
            canonical = "OOM",
            domainHintPattern = boundaryRegex("oom|jvm|内存|排查"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("a\\s+n\\s+r"),
            canonical = "ANR",
            domainHintPattern = boundaryRegex("anr|android|主线程|卡顿"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("sense[ -]+voice"),
            canonical = "SenseVoice",
            domainHintPattern = boundaryRegex("sensevoice|asr|语音识别|onnx"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        MixedRule(
            pattern = boundaryRegex("deep[ -]+seek"),
            canonical = "DeepSeek",
            domainHintPattern = boundaryRegex("deepseek|大模型|llm"),
            reason = AsrCorrectionReason.MIXED_HOTWORD,
            allowWithoutContextIfTechCueInSentence = true,
        ),
        // Context-disambiguated Chinese homophones
        MixedRule(
            pattern = Regex("携程"),
            canonical = "协程",
            domainHintPattern = coroutineContextCue,
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            requireContextCue = coroutineContextCue,
            negativeSentenceCue = travelNegativeCue,
        ),
        MixedRule(
            pattern = Regex("刀客"),
            canonical = "Docker",
            domainHintPattern = dockerContextCue,
            reason = AsrCorrectionReason.CONTEXT_DISAMBIGUATION,
            requireContextCue = dockerContextCue,
        ),
    )

    private val legacyCaseFixes = listOf(
        boundaryRegex("mysql") to "MySQL",
        boundaryRegex("redis") to "Redis",
        boundaryRegex("jwt") to "JWT",
    )

    private data class ReplacementCandidate(
        val startIndex: Int,
        val endIndex: Int,
        val original: String,
        val replacement: String,
        val reason: AsrCorrectionReason,
        val evidence: List<String>,
    )

    fun correct(
        rawText: String,
        contextHints: String = "",
        recentConversationContext: String = "",
        vocabularyEntries: List<TechnicalVocabularyEntry> = emptyList(),
    ): AsrCorrectionResult {
        if (rawText.isEmpty()) return AsrCorrectionResult(rawText = rawText, correctedText = rawText)

        val combinedContext = listOf(contextHints, recentConversationContext)
            .filter(String::isNotBlank)
            .joinToString("\n")
        val disabledKeys = vocabularyEntries
            .filter { it.isDisabled }
            .map { TechnicalVocabularyValidator.canonicalKey(it.term) }
            .toHashSet()
        val activeEntries = vocabularyEntries.filter { it.isActive }

        // Pass 1: Official conservative TechnicalVocabularyMatcher (canonical casing + user-confirmed aliases)
        val vocabResult = TechnicalVocabularyMatcher.suggestCorrection(
            text = rawText,
            entries = activeEntries,
            contextHints = combinedContext,
        )
        val workingText = vocabResult.suggestedText
        val spans = vocabResult.matches.map { match ->
            AsrCorrectionSpan(
                original = match.originalSpan,
                replacement = match.replacement,
                startIndex = match.startIndex,
                endIndex = match.endIndex,
                reason = if (match.basis == TechnicalVocabularyMatchBasis.CANONICAL_CASE_NORMALIZATION) {
                    AsrCorrectionReason.VOCABULARY_CANONICAL
                } else {
                    AsrCorrectionReason.VOCABULARY_CONFIRMED_ALIAS
                },
                evidence = match.contextEvidence,
            )
        }.toMutableList()

        // Pass 2: Mixed-language hotwords + context disambiguation + spaced active vocabulary compounds
        val dynamicSpacedRules = buildDynamicSpacedCompoundRules(activeEntries)
        val candidates = ArrayList<ReplacementCandidate>()

        for (rule in mixedRules) {
            if (TechnicalVocabularyValidator.canonicalKey(rule.canonical) in disabledKeys) continue
            collectCandidatesForRule(workingText, rule, combinedContext, recentConversationContext, candidates)
        }
        for (rule in dynamicSpacedRules) {
            if (TechnicalVocabularyValidator.canonicalKey(rule.canonical) in disabledKeys) continue
            collectCandidatesForRule(workingText, rule, combinedContext, recentConversationContext, candidates)
        }
        for ((pattern, canonical) in legacyCaseFixes) {
            if (TechnicalVocabularyValidator.canonicalKey(canonical) in disabledKeys) continue
            for (match in pattern.findAll(workingText)) {
                if (match.value == canonical) continue
                val start = match.range.first
                val end = match.range.last + 1
                if (TechnicalVocabularyMatcher.isInsideCodeOrIdentifier(workingText, start, end)) {
                    continue
                }
                candidates.add(
                    ReplacementCandidate(
                        startIndex = start,
                        endIndex = end,
                        original = match.value,
                        replacement = canonical,
                        reason = AsrCorrectionReason.MIXED_HOTWORD,
                        evidence = emptyList(),
                    ),
                )
            }
        }

        if (candidates.isEmpty()) {
            return AsrCorrectionResult(
                rawText = rawText,
                correctedText = workingText,
                spans = spans,
            )
        }

        candidates.sortWith(
            compareByDescending<ReplacementCandidate> { it.endIndex - it.startIndex }
                .thenBy { it.startIndex },
        )
        val occupied = BooleanArray(workingText.length)
        val accepted = ArrayList<ReplacementCandidate>()
        for (candidate in candidates) {
            var overlaps = false
            for (i in candidate.startIndex until candidate.endIndex) {
                if (occupied[i]) {
                    overlaps = true
                    break
                }
            }
            if (overlaps) continue
            for (i in candidate.startIndex until candidate.endIndex) {
                occupied[i] = true
            }
            if (candidate.original != candidate.replacement) {
                accepted.add(candidate)
            }
        }

        if (accepted.isEmpty()) {
            return AsrCorrectionResult(
                rawText = rawText,
                correctedText = workingText,
                spans = spans,
            )
        }

        accepted.sortBy { it.startIndex }
        val builder = StringBuilder(workingText.length + 16)
        var cursor = 0
        for (item in accepted) {
            builder.append(workingText, cursor, item.startIndex)
            builder.append(item.replacement)
            cursor = item.endIndex
            spans.add(
                AsrCorrectionSpan(
                    original = item.original,
                    replacement = item.replacement,
                    startIndex = item.startIndex,
                    endIndex = item.endIndex,
                    reason = item.reason,
                    evidence = item.evidence,
                ),
            )
        }
        builder.append(workingText, cursor, workingText.length)

        return AsrCorrectionResult(
            rawText = rawText,
            correctedText = builder.toString(),
            spans = spans.sortedBy { it.startIndex },
        )
    }

    private fun collectCandidatesForRule(
        text: String,
        rule: MixedRule,
        combinedContext: String,
        recentConversationContext: String,
        out: MutableList<ReplacementCandidate>,
    ) {
        for (match in rule.pattern.findAll(text)) {
            if (match.value == rule.canonical) continue
            val start = match.range.first
            val end = match.range.last + 1
            val (sentenceStart, sentenceEnd) = findSentenceBounds(text, start, end)
            val sentence = text.substring(sentenceStart, sentenceEnd)
            val localStart = start - sentenceStart
            val localEnd = end - sentenceStart
            val sentenceWithoutTarget = sentence.substring(0, localStart) + " " + sentence.substring(localEnd)

            // Never rewrite inside code spans, dot-access, paths, snake/kebab identifiers, or function calls.
            if (TechnicalVocabularyMatcher.isInsideCodeOrIdentifier(text, start, end)) {
                continue
            }

            if (rule.skipWhenSystemNameBefore &&
                systemNameBeforeVersionCue.containsMatchIn(sentence.substring(0, localStart))
            ) {
                continue
            }

            if (rule.requireRecentConversationCue != null &&
                !rule.requireRecentConversationCue.containsMatchIn(recentConversationContext)
            ) {
                continue
            }

            if (rule.negativeSentenceCue != null && rule.negativeSentenceCue.containsMatchIn(sentence)) {
                continue
            }

            if (rule.skipOrdinaryEnglishAlsoToo && isOrdinaryEnglishAlsoToo(sentence, localStart, localEnd)) {
                continue
            }

            // Guard English-only prose preceded by ordinary determiners (e.g. "a post circle", "the sequel")
            if (!rule.skipEnglishDeterminerGuard && hasDeterminerBeforeInPureEnglish(sentence, localStart)) {
                continue
            }

            val candidateReplacement = if (rule.appendTrailingSpaceBeforeWord) {
                val nextChar = text.getOrNull(end)
                if (nextChar != null && nextChar.isLetterOrDigit()) "${rule.canonical} " else rule.canonical
            } else {
                rule.canonical
            }

            if (rule.unconditional) {
                out.add(
                    ReplacementCandidate(
                        startIndex = start,
                        endIndex = end,
                        original = match.value,
                        replacement = candidateReplacement,
                        reason = rule.reason,
                        evidence = listOf("device_corpus_rule"),
                    ),
                )
                continue
            }

            if (rule.requireSameSentenceCue != null) {
                val hasCue = rule.requireSameSentenceCue.containsMatchIn(sentenceWithoutTarget)
                if (!hasCue) continue
                out.add(
                    ReplacementCandidate(
                        startIndex = start,
                        endIndex = end,
                        original = match.value,
                        replacement = candidateReplacement,
                        reason = rule.reason,
                        evidence = listOf("sentence_integration_cue"),
                    ),
                )
                continue
            }

            if (rule.requireDomainAndSentenceCue != null) {
                val hasDomain = combinedContext.isNotBlank() && rule.domainHintPattern.containsMatchIn(combinedContext)
                if (!hasDomain) continue
                val hasCueInSentence = rule.requireDomainAndSentenceCue.containsMatchIn(sentenceWithoutTarget)
                if (!hasCueInSentence) continue
                out.add(
                    ReplacementCandidate(
                        startIndex = start,
                        endIndex = end,
                        original = match.value,
                        replacement = candidateReplacement,
                        reason = rule.reason,
                        evidence = listOf("context:${rule.canonical}", "sentence_domain_cue"),
                    ),
                )
                continue
            }

            if (rule.requireBothDomainAndNearbyCue) {
                val hasDomain = combinedContext.isNotBlank() && rule.domainHintPattern.containsMatchIn(combinedContext)
                if (!hasDomain) continue
                val hasNearbyCue = legacyStrictProximityCue.findAll(sentence).any { cue ->
                    val cueStart = sentenceStart + cue.range.first
                    val cueEnd = sentenceStart + cue.range.last
                    (cueEnd < start || cueStart > match.range.last) &&
                        minOf(abs(start - cueEnd), abs(cueStart - match.range.last)) <= 28
                }
                if (!hasNearbyCue) continue
                out.add(
                    ReplacementCandidate(
                        startIndex = start,
                        endIndex = end,
                        original = match.value,
                        replacement = candidateReplacement,
                        reason = rule.reason,
                        evidence = listOf("context:${rule.canonical}"),
                    ),
                )
                continue
            }

            if (rule.requireContextCue != null) {
                val inSentence = rule.requireContextCue.containsMatchIn(sentenceWithoutTarget)
                val inContext = combinedContext.isNotBlank() && rule.requireContextCue.containsMatchIn(combinedContext)
                if (!inSentence && !inContext) continue
                // Require at least one tech cue in sentence or explicit domain cue in conversation context.
                if (!inSentence && !sentenceTechnicalCue.containsMatchIn(sentenceWithoutTarget)) continue
                out.add(
                    ReplacementCandidate(
                        startIndex = start,
                        endIndex = end,
                        original = match.value,
                        replacement = candidateReplacement,
                        reason = rule.reason,
                        evidence = listOf(if (inSentence) "sentence_cue" else "conversation_context"),
                    ),
                )
                continue
            }

            val hasDomain = combinedContext.isNotBlank() && rule.domainHintPattern.containsMatchIn(combinedContext)
            val hasSentenceCue = sentenceTechnicalCue.containsMatchIn(sentenceWithoutTarget)
            if (hasDomain || (rule.allowWithoutContextIfTechCueInSentence && hasSentenceCue)) {
                val evidence = buildList {
                    if (hasDomain) add("context:${rule.canonical}")
                    if (hasSentenceCue) add("sentence_tech_cue")
                }
                out.add(
                    ReplacementCandidate(
                        startIndex = start,
                        endIndex = end,
                        original = match.value,
                        replacement = candidateReplacement,
                        reason = rule.reason,
                        evidence = evidence,
                    ),
                )
            }
        }
    }

    /**
     * Builds conservative space/hyphen split rules for active CamelCase terms from the user's vocabulary
     * (e.g., confirmed "GraphRAG" -> recognizes "graph rag", "DataStore" -> "data store").
     */
    private fun buildDynamicSpacedCompoundRules(activeEntries: List<TechnicalVocabularyEntry>): List<MixedRule> {
        val rules = ArrayList<MixedRule>()
        val camelSplitRegex = Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")
        for (entry in activeEntries) {
            if (entry.ambiguous) continue
            val term = entry.term.trim()
            if (term.length < 5 || term.contains(' ')) continue
            if (!term.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) continue
            val parts = term.split(camelSplitRegex).filter { it.isNotEmpty() }
            if (parts.size != 2 || parts.any { it.length < 2 }) continue
            val spacedPattern = boundaryRegex("${Regex.escape(parts[0])}[ -]+${Regex.escape(parts[1])}")
            rules.add(
                MixedRule(
                    pattern = spacedPattern,
                    canonical = term,
                    domainHintPattern = TechnicalVocabularyMatcher.compileBoundaryRegex(term),
                    reason = AsrCorrectionReason.VOCABULARY_CANONICAL,
                    allowWithoutContextIfTechCueInSentence = true,
                ),
            )
        }
        return rules
    }

    /**
     * Local per-match guard evaluated strictly inside the current sentence slice so a preceding
     * line (e.g. "That is\rAlso Too with Spring?") can never leak a copula into this match.
     */
    private fun isOrdinaryEnglishAlsoToo(sentence: String, localStart: Int, localEnd: Int): Boolean {
        val before = sentence.substring(0, localStart)
        if (alsoTooCopulaOrAdverbBefore.containsMatchIn(before)) return true
        // A clear integration/auth verb or preposition before the match marks it as a technical
        // object, so a following adverb/modifier (e.g. "directly") must not skip the rewrite.
        if (alsoTooTechnicalObjectBefore.containsMatchIn(before)) return false
        val after = sentence.substring(localEnd)
        val nextWord = alsoTooFollowingWord.find(after)?.groupValues?.get(1) ?: return false
        if (nextWord.lowercase(Locale.US) in alsoTooFollowingFunctionWord) return false
        if (alsoTooCue.containsMatchIn(nextWord)) return false
        return true
    }

    private fun findSentenceBounds(text: String, start: Int, end: Int): Pair<Int, Int> {
        val sentenceStart = if (start <= 0) 0 else text.lastIndexOfAny(sentenceDelimiters, start - 1) + 1
        val sentenceEnd = if (end >= text.length) text.length else text.indexOfAny(sentenceDelimiters, end).let {
            if (it < 0) text.length else it
        }
        return sentenceStart to sentenceEnd
    }

    private val pureEnglishDeterminerBefore = Regex("(?i)(?<![A-Za-z0-9_])(?:a|an|the|this|that|my|your|our|their|his|her)$")
    private val cjkCharRegex = Regex("[\\p{IsHan}]")

    private fun hasDeterminerBeforeInPureEnglish(sentence: String, localStart: Int): Boolean {
        if (cjkCharRegex.containsMatchIn(sentence)) return false
        val before = sentence.substring(0, localStart).trimEnd()
        return before.isNotEmpty() && pureEnglishDeterminerBefore.containsMatchIn(before)
    }

    private fun boundaryRegex(inner: String): Regex =
        Regex("(?i)(?<![A-Za-z0-9_])(?:$inner)(?![A-Za-z0-9_])")
}
