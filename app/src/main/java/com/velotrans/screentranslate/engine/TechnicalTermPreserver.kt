package com.velotrans.screentranslate.engine

import java.util.Locale

data class MaskedText(
    val maskedText: String,
    val placeholders: Map<String, String>,
    val skipTranslationCompletely: Boolean
)

/**
 * Preserves specialized/technical terminology ("Giữ nguyên từ ngữ chuyên ngành")
 * by identifying domain terms, acronyms, code identifiers, URLs, units, and user-defined words,
 * masking them with translation-inert tokens before neural translation, and restoring them verbatim.
 */
object TechnicalTermPreserver {

    private val BUILTIN_MULTI_WORD_TERMS: List<String> = listOf(
        "Pull Request", "Merge Request", "Machine Learning", "Deep Learning",
        "Neural Network", "Large Language Model", "Design System", "Smart Contract",
        "Dependency Injection", "Clean Architecture", "Event Loop", "Load Balancer",
        "Reverse Proxy", "Rate Limiting", "Feature Flag", "Blue-Green Deployment",
        "Zero Trust", "End-to-End Encryption", "Two-Factor Authentication",
        "Continuous Integration", "Continuous Delivery", "Unit Test", "Integration Test",
        "API Gateway", "Service Mesh", "Message Queue", "Graph Database",
        "Vector Database", "Fine-Tuning", "Prompt Engineering", "Context Window",
        "Garbage Collection", "Memory Leak", "Race Condition", "Stack Overflow",
        "Version Control", "Open Source", "Dark Mode", "Push Notification"
    ).sortedByDescending { it.length }

    private val BUILTIN_SINGLE_TERMS: Set<String> = setOf(
        // Software / CS / Cloud / AI
        "api", "apis", "rest", "restful", "graphql", "grpc", "sdk", "ndk", "cli", "gui", "tui",
        "ide", "json", "yaml", "yml", "xml", "html", "css", "scss", "sql", "nosql",
        "docker", "kubernetes", "k8s", "helm", "terraform", "ansible", "jenkins",
        "git", "github", "gitlab", "bitbucket", "commit", "branch", "rebase", "stash", "merge",
        "devops", "devsecops", "mlops", "ci/cd", "backend", "frontend", "fullstack",
        "framework", "library", "middleware", "microservice", "microservices", "serverless",
        "webhook", "webhooks", "websocket", "websockets", "oauth", "oauth2", "oidc", "jwt",
        "ssl", "tls", "https", "http", "dns", "cdn", "vpn", "tcp", "udp", "ssh", "sftp", "ftp",
        "ipv4", "ipv6", "cidr", "nat", "vlan", "dhcp", "mqtt", "smtp", "imap",
        "firewall", "proxy", "cache", "caching", "latency", "throughput", "bandwidth",
        "thread", "threads", "coroutine", "coroutines", "async", "await", "mutex", "semaphore",
        "deadlock", "compiler", "interpreter", "runtime", "bytecode", "kernel", "firmware",
        "bios", "uefi", "bootloader", "hypervisor", "sandbox", "container", "pod", "cluster",
        "gpu", "cpu", "npu", "tpu", "ram", "rom", "vram", "ssd", "hdd", "nvme", "raid",
        "bluetooth", "wi-fi", "wifi", "nfc", "usb-c", "hdmi", "displayport", "thunderbolt",
        "llm", "llms", "ai", "ml", "nlp", "cv", "ocr", "tts", "stt", "rag", "lora", "qlora",
        "prompt", "token", "tokens", "embedding", "embeddings", "transformer", "transformers",
        "dataset", "checkpoint", "inference", "benchmark", "overfitting", "backpropagation",
        "gradient", "tensor", "quantization", "distillation", "hallucination",
        "android", "ios", "kotlin", "java", "python", "swift", "flutter", "dart", "react",
        "nextjs", "vue", "angular", "typescript", "javascript", "nodejs", "rust", "golang",
        "linux", "ubuntu", "macos", "windows", "postgresql", "postgres", "mysql", "sqlite",
        "mongodb", "redis", "kafka", "rabbitmq", "elasticsearch", "nginx", "apache",
        "firebase", "supabase", "aws", "gcp", "azure", "cloudflare", "vercel", "stripe",
        "regex", "regexp", "uuid", "guid", "hash", "sha256", "md5", "aes", "rsa", "hmac",
        "sdk", "apk", "aab", "ipa", "dmg", "exe", "dll", "so", "wasm",

        // Product / Business / Finance / Marketing
        "roi", "kpi", "kpis", "okr", "okrs", "ebitda", "p&l", "b2b", "b2c", "c2c", "d2c",
        "saas", "paas", "iaas", "crm", "erp", "cms", "lms", "pos",
        "seo", "sem", "ctr", "cpc", "cpm", "cpa", "roas", "ltv", "cac", "arpu", "mrr", "arr",
        "churn", "funnel", "mvp", "poc", "pmf", "ux", "ui", "ui/ux", "wireframe", "prototype",
        "mockup", "figma", "agile", "scrum", "sprint", "backlog", "kanban", "standup",
        "stakeholder", "ipo", "m&a", "fintech", "insurtech", "edtech", "medtech",
        "blockchain", "defi", "nft", "web3", "dao", "dex", "cex", "staking", "airdrop",

        // Engineering / Hardware / Media / Science / Medical
        "cad", "cam", "cae", "cnc", "plc", "scada", "iot", "iiot", "pcb", "pwm", "fpga", "asic",
        "mcu", "soc", "gpio", "uart", "spi", "i2c", "can", "rs485", "modbus", "lidar", "radar",
        "led", "oled", "amoled", "ltpo", "hdr", "hdr10", "fps", "dpi", "ppi", "rgb", "rgba",
        "cmyk", "srgb", "raw", "hevc", "h264", "h265", "av1", "vp9", "mp4", "mkv", "flac", "wav",
        "pdf", "docx", "xlsx", "csv", "svg", "png", "jpeg", "webp",
        "dna", "rna", "mrna", "pcr", "mri", "ecg", "ekg", "eeg", "icu", "bmi", "spo2", "bp",
        "who", "fda", "iso", "ieee", "rfc", "gdpr", "hipaa", "soc2", "pci-dss"
    )

    // Matches URLs, emails, handles, hashtags, version numbers, camelCase/PascalCase/snake_case,
    // alphanumeric tech codes (K8S, H264, CO2, O2, MP4, Web3), or technical units like 120Hz, 64GB, 500ms
    // Note: Pure uppercase normal English words (HOME, PLAY, SEND, SEARCH) are NOT matched blindly;
    // real technical acronyms (API, SDK, CPU, GPU, HTTP, ROI, MRI...) are matched via BUILTIN_SINGLE_TERMS.
    private val TECHNICAL_PATTERN = Regex(
        """https?://\S+|""" +
            """\b[\w.+-]+@[\w-]+\.[\w.-]+\b|""" +
            """[@#][A-Za-z0-9_.-]+|""" +
            """\bv\d+\.\d+(?:\.\d+)*(?:-[A-Za-z0-9.]+)?\b|""" +
            """\b[a-z]+[A-Z][A-Za-z0-9]*\b|""" + // camelCase
            """\b[A-Z][a-z]+[A-Z][A-Za-z0-9]*\b|""" + // PascalCase (e.g., RecyclerView, JetPack)
            """\b[A-Za-z0-9]+_[A-Za-z0-9_]+\b|""" + // snake_case / CONSTANT_CASE
            """\b\d+(?:\.\d+)?(?:ms|us|ns|Hz|kHz|MHz|GHz|KB|MB|GB|TB|Kbps|Mbps|Gbps|mAh|kWh|dBm|mmHg|px|dp|sp|fps)\b|""" +
            """\b[A-Z]{1,4}\d+[A-Z0-9]*\b""" // Alphanumeric technical codes (K8S, H264, CO2, O2, MP4, IP4)
    )

    private val COMMON_NON_TECH_ACRONYMS: Set<String> = setOf(
        "OK", "NO", "OR", "IF", "IN", "ON", "AT", "TO", "BY", "OF", "UP", "GO", "DO",
        "AM", "PM", "US", "UK", "EU", "VN", "MY", "ME", "WE", "HE", "IT", "IS", "BE",
        "AN", "AS", "SO", "HI", "BYE", "YES", "ALL", "NEW", "HOT", "TOP", "PRO", "MAX",
        "NOW", "ADD", "GET", "SET", "END", "OFF", "ONE", "TWO", "DAY", "THE", "AND", "FOR"
    )

    fun mask(
        text: String,
        enabled: Boolean,
        customTerms: Set<String> = emptySet()
    ): MaskedText {
        if (!enabled || text.isBlank()) {
            return MaskedText(text, emptyMap(), skipTranslationCompletely = false)
        }

        val trimmed = text.trim()
        val lowerTrimmed = trimmed.lowercase(Locale.ROOT)

        // Fast path: if entire string is a known technical term or pure custom term, skip translation completely
        if (lowerTrimmed in BUILTIN_SINGLE_TERMS ||
            customTerms.any { it.equals(trimmed, ignoreCase = true) } ||
            BUILTIN_MULTI_WORD_TERMS.any { it.equals(trimmed, ignoreCase = true) }
        ) {
            return MaskedText(text, emptyMap(), skipTranslationCompletely = true)
        }

        // Collect all matched spans [start, end) without overlaps
        val spans = ArrayList<IntRange>()

        // 1. User custom terms first (highest priority)
        for (term in customTerms.sortedByDescending { it.length }) {
            if (term.isBlank()) continue
            val regex = Regex("(?i)(?<!\\w)${Regex.escape(term)}(?!\\w)")
            regex.findAll(text).forEach { m -> addNonOverlapping(spans, m.range) }
        }

        // 2. Multi-word domain phrases
        for (phrase in BUILTIN_MULTI_WORD_TERMS) {
            val regex = Regex("(?i)(?<!\\w)${Regex.escape(phrase)}(?!\\w)")
            regex.findAll(text).forEach { m -> addNonOverlapping(spans, m.range) }
        }

        // 3. Regex technical tokens (URLs, camelCase, snake_case, units, acronyms)
        TECHNICAL_PATTERN.findAll(text).forEach { m ->
            val token = m.value
            if (token.uppercase(Locale.ROOT) !in COMMON_NON_TECH_ACRONYMS) {
                addNonOverlapping(spans, m.range)
            }
        }

        // 4. Built-in single-word technical terms
        val wordRegex = Regex("[A-Za-z0-9][A-Za-z0-9/&-]*[A-Za-z0-9]|[A-Za-z]{2,}")
        wordRegex.findAll(text).forEach { m ->
            val lower = m.value.lowercase(Locale.ROOT)
            if (lower in BUILTIN_SINGLE_TERMS) {
                addNonOverlapping(spans, m.range)
            }
        }

        if (spans.isEmpty()) {
            return MaskedText(text, emptyMap(), skipTranslationCompletely = false)
        }

        spans.sortBy { it.first }

        // Check if virtually the entire text is covered by technical terms + punctuation/spaces
        val coveredChars = spans.sumOf { it.last - it.first + 1 }
        val nonWhitespaceChars = text.count { !it.isWhitespace() && it !in ".,:;!?()[]{}-–—/\\|\"'" }
        if (nonWhitespaceChars > 0 && coveredChars >= nonWhitespaceChars) {
            return MaskedText(text, emptyMap(), skipTranslationCompletely = true)
        }

        val sb = StringBuilder(text.length + spans.size * 8)
        val placeholders = LinkedHashMap<String, String>(spans.size)
        var cursor = 0

        spans.forEachIndexed { idx, range ->
            if (range.first > cursor) {
                sb.append(text, cursor, range.first)
            }
            val token = "XQZ${idx}Q"
            placeholders[token] = text.substring(range.first, range.last + 1)
            sb.append(token)
            cursor = range.last + 1
        }
        if (cursor < text.length) {
            sb.append(text, cursor, text.length)
        }

        return MaskedText(
            maskedText = sb.toString(),
            placeholders = placeholders,
            skipTranslationCompletely = false
        )
    }

    fun restore(translatedText: String, placeholders: Map<String, String>): String {
        if (placeholders.isEmpty()) return translatedText
        var result = translatedText
        for ((token, original) in placeholders) {
            // Allow flexible spacing/casing if the NMT model altered whitespace around the token
            val indexPart = token.removePrefix("XQZ").removeSuffix("Q")
            val flexibleRegex = Regex("(?i)XQZ\\s*${Regex.escape(indexPart)}\\s*Q")
            result = flexibleRegex.replace(result) { Regex.escapeReplacement(original) }
        }
        return result
    }

    private fun addNonOverlapping(spans: MutableList<IntRange>, candidate: IntRange) {
        val overlaps = spans.any { existing ->
            candidate.first <= existing.last && existing.first <= candidate.last
        }
        if (!overlaps) {
            spans.add(candidate)
        }
    }
}
