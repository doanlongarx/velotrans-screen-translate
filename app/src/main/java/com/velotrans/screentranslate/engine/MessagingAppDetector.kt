package com.velotrans.screentranslate.engine

import java.util.Locale

/**
 * Detects messaging & chat applications so that Bidirectional Reverse Translation (A <-> B)
 * automatically activates when chatting, while still permitting manual override.
 */
object MessagingAppDetector {

    private val KNOWN_MESSAGING_PACKAGES: Set<String> = setOf(
        "com.zing.zalo",
        "com.facebook.orca",
        "com.facebook.mlite",
        "com.whatsapp",
        "com.whatsapp.w4b",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "nekox.messenger",
        "tw.nekomimi.nekogram",
        "com.viber.voip",
        "jp.naver.line.android",
        "com.tencent.mm", // WeChat
        "com.tencent.mobileqq", // QQ
        "com.kakao.talk",
        "com.discord",
        "com.Slack",
        "org.thoughtcrime.securesms", // Signal
        "com.microsoft.teams",
        "com.skype.raider",
        "com.google.android.apps.messaging",
        "com.google.android.apps.dynamite", // Google Chat
        "com.samsung.android.messaging",
        "com.android.mms",
        "com.snapchat.android",
        "com.instagram.android",
        "com.larksuite.suite",
        "com.ss.android.lark",
        "im.vector.app", // Element
        "com.mattermost.rn",
        "com.imo.android.imoim",
        "com.textra",
        "com.simplemobiletools.smsmessenger"
    )

    private val MESSAGING_PACKAGE_KEYWORDS: List<String> = listOf(
        ".messenger",
        ".messaging",
        ".chat",
        ".sms",
        ".mms",
        "telegram",
        "whatsapp",
        "zalo"
    )

    fun isMessagingApp(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (packageName in KNOWN_MESSAGING_PACKAGES) return true
        val lower = packageName.lowercase(Locale.ROOT)
        return MESSAGING_PACKAGE_KEYWORDS.any { lower.contains(it) }
    }
}
