package com.velotrans.screentranslate

import com.google.mlkit.nl.translate.TranslateLanguage
import com.velotrans.screentranslate.data.AppPreferencesRepository
import com.velotrans.screentranslate.data.AppTranslationConfig
import com.velotrans.screentranslate.data.BidirectionalMode
import com.velotrans.screentranslate.data.GlobalSettings
import com.velotrans.screentranslate.data.SupportedLanguages
import com.velotrans.screentranslate.engine.GoogleOnlineTranslator
import com.velotrans.screentranslate.engine.MessagingAppDetector
import com.velotrans.screentranslate.engine.SecurityGuard
import com.velotrans.screentranslate.engine.SettingsScreenDetector
import com.velotrans.screentranslate.engine.TechnicalTermPreserver
import com.velotrans.screentranslate.engine.TranslationEngine
import com.velotrans.screentranslate.overlay.MarqueeAnimator
import com.velotrans.screentranslate.updater.AppUpdateManager
import com.velotrans.screentranslate.updater.VersionComparator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class VeloTransCoreEngineTest {

    @Test
    fun securityGuard_blocksVietnameseAndGlobalBankingApps() {
        val blockedPackages = listOf(
            "com.VCB",
            "vn.com.techcombank.bb.app",
            "com.mbmobile",
            "com.vnpay.bidv",
            "com.mservice.momotransfer",
            "vn.com.vng.zalopay",
            "com.vnid",
            "com.binance.dev",
            "com.x8bit.bitwarden",
            "com.example.mynewbankapp"
        )
        for (pkg in blockedPackages) {
            val res = SecurityGuard.checkPackage(pkg)
            assertTrue("Expected $pkg to be blocked", res.isBlocked)
        }
    }

    @Test
    fun securityGuard_allowsRegularSocialAndBrowserApps() {
        val allowed = listOf(
            "com.zing.zalo" to "Zalo",
            "com.android.chrome" to "Chrome",
            "com.twitter.android" to "X",
            "com.spotify.music" to "Spotify",
            "com.mxtech.videoplayer.ad" to "MX Player"
        )
        for ((pkg, label) in allowed) {
            val res = SecurityGuard.checkPackage(pkg, label)
            assertFalse("Expected $pkg ($label) NOT to be blocked", res.isBlocked)
        }
    }

    @Test
    fun securityGuard_blocksPasswordAndBiometricRuntimeScreens() {
        assertTrue(
            SecurityGuard.checkRuntimeScreen(
                packageName = "com.example.shop",
                className = "com.example.shop.MainActivity",
                hasPasswordFieldVisible = true
            ).isBlocked
        )
        assertTrue(
            SecurityGuard.checkRuntimeScreen(
                packageName = "com.example.shop",
                className = "com.example.shop.BiometricVerifyActivity",
                hasPasswordFieldVisible = false
            ).isBlocked
        )
        assertFalse(
            SecurityGuard.checkRuntimeScreen(
                packageName = "com.example.shop",
                className = "com.example.shop.ProductDetailActivity",
                hasPasswordFieldVisible = false
            ).isBlocked
        )
    }

    @Test
    fun messagingDetector_identifiesChatAppsAccurately() {
        assertTrue(MessagingAppDetector.isMessagingApp("com.zing.zalo"))
        assertTrue(MessagingAppDetector.isMessagingApp("com.facebook.orca"))
        assertTrue(MessagingAppDetector.isMessagingApp("com.whatsapp"))
        assertTrue(MessagingAppDetector.isMessagingApp("org.telegram.messenger"))
        assertTrue(MessagingAppDetector.isMessagingApp("com.discord"))
        assertFalse(MessagingAppDetector.isMessagingApp("com.android.chrome"))
        assertFalse(MessagingAppDetector.isMessagingApp("com.google.android.youtube"))
    }

    @Test
    fun settingsDetector_detectsAppSettingsByClassHeaderAndViewId() {
        assertTrue(
            SettingsScreenDetector.isSettingsScreen(
                packageName = "com.zing.zalo",
                activityClassName = "com.zing.zalo.ui.SettingsActivity",
                topBarTexts = emptyList()
            )
        )
        assertTrue(
            SettingsScreenDetector.isSettingsScreen(
                packageName = "org.telegram.messenger",
                activityClassName = "org.telegram.ui.LaunchActivity",
                topBarTexts = listOf("Cài đặt")
            )
        )
        assertTrue(
            SettingsScreenDetector.isSettingsScreen(
                packageName = "com.twitter.android",
                activityClassName = "com.twitter.app.MainActivity",
                topBarTexts = listOf("Settings & privacy")
            )
        )
        assertTrue(
            SettingsScreenDetector.isSettingsScreen(
                packageName = "com.example.app",
                activityClassName = "com.example.app.HomeActivity",
                topBarTexts = listOf("Profile"),
                viewIds = listOf("com.example.app:id/settings_recycler")
            )
        )
        assertFalse(
            SettingsScreenDetector.isSettingsScreen(
                packageName = "org.telegram.messenger",
                activityClassName = "org.telegram.ui.ChatActivity",
                topBarTexts = listOf("John Doe", "last seen recently")
            )
        )
    }

    @Test
    fun technicalTermPreserver_skipsPureTechnicalTermsAndRestoresInSentenceTerms() {
        // Pure technical terms skip translation completely
        assertTrue(TechnicalTermPreserver.mask("Kubernetes", enabled = true).skipTranslationCompletely)
        assertTrue(TechnicalTermPreserver.mask("Pull Request", enabled = true).skipTranslationCompletely)
        assertTrue(TechnicalTermPreserver.mask("RecyclerView", enabled = true).skipTranslationCompletely)

        // Sentence with mixed natural language + technical terms
        val input = "Please deploy Docker and check REST API latency under 120ms"
        val masked = TechnicalTermPreserver.mask(input, enabled = true)
        assertFalse(masked.skipTranslationCompletely)
        assertTrue(masked.placeholders.values.contains("Docker"))
        assertTrue(masked.placeholders.values.contains("REST"))
        assertTrue(masked.placeholders.values.contains("API"))
        assertTrue(masked.placeholders.values.contains("latency"))
        assertTrue(masked.placeholders.values.contains("120ms"))

        // Simulated neural translation output that alters spacing around a placeholder
        val fakeTranslated = masked.maskedText
            .replace("Please deploy", "Vui lòng triển khai")
            .replace("and check", "và kiểm tra")
            .replace("under", "dưới")
            .replace("XQZ0Q", "XQZ 0 Q")

        val restored = TechnicalTermPreserver.restore(fakeTranslated, masked.placeholders)
        assertTrue(restored.contains("Docker"))
        assertTrue(restored.contains("REST"))
        assertTrue(restored.contains("API"))
        assertTrue(restored.contains("latency"))
        assertTrue(restored.contains("120ms"))
        assertTrue(restored.contains("Vui lòng triển khai"))
    }

    @Test
    fun technicalTermPreserver_respectsCustomTermsAndDisabledFlag() {
        val maskedCustom = TechnicalTermPreserver.mask(
            text = "Check MyCustomTerm in logs",
            enabled = true,
            customTerms = setOf("MyCustomTerm")
        )
        assertTrue(maskedCustom.placeholders.values.contains("MyCustomTerm"))

        val disabled = TechnicalTermPreserver.mask("Deploy Docker API", enabled = false)
        assertFalse(disabled.skipTranslationCompletely)
        assertTrue(disabled.placeholders.isEmpty())
        assertEquals("Deploy Docker API", disabled.maskedText)

        // Regular uppercase UI buttons must NOT be mistaken for technical acronyms
        for (uiWord in listOf("HOME", "PLAY", "SEND", "SEARCH", "WATCH", "LIVE", "MENU", "SAVE")) {
            assertFalse(
                "Expected UI word '$uiWord' to still be translated",
                TechnicalTermPreserver.mask(uiWord, enabled = true).skipTranslationCompletely
            )
        }
    }

    @Test
    fun deviceLanguageAndPerAppConfigInheritanceWorkCorrectly() {
        assertEquals(TranslateLanguage.VIETNAMESE, SupportedLanguages.detectDeviceLanguageCode(Locale("vi", "VN")))
        assertEquals(TranslateLanguage.JAPANESE, SupportedLanguages.detectDeviceLanguageCode(Locale.JAPAN))
        assertEquals(TranslateLanguage.CHINESE, SupportedLanguages.detectDeviceLanguageCode(Locale.SIMPLIFIED_CHINESE))

        val settings = GlobalSettings(
            sourceLanguage = SupportedLanguages.AUTO_CODE,
            targetLanguage = TranslateLanguage.VIETNAMESE,
            appConfigs = mapOf(
                "com.game.jp" to AppTranslationConfig(
                    packageName = "com.game.jp",
                    enabled = true,
                    sourceLanguage = TranslateLanguage.JAPANESE,
                    targetLanguage = TranslateLanguage.ENGLISH,
                    bidirectionalMode = BidirectionalMode.FORCE_OFF
                ),
                "com.zing.zalo" to AppTranslationConfig(
                    packageName = "com.zing.zalo",
                    enabled = true,
                    sourceLanguage = null,
                    targetLanguage = null,
                    bidirectionalMode = BidirectionalMode.AUTO_BY_APP_TYPE
                )
            )
        )

        assertEquals(TranslateLanguage.JAPANESE, settings.getEffectiveSourceLang("com.game.jp"))
        assertEquals(TranslateLanguage.ENGLISH, settings.getEffectiveTargetLang("com.game.jp"))
        assertEquals(SupportedLanguages.AUTO_CODE, settings.getEffectiveSourceLang("com.zing.zalo"))
        assertEquals(TranslateLanguage.VIETNAMESE, settings.getEffectiveTargetLang("com.zing.zalo"))
        assertFalse(settings.isAppAutoTranslateEnabled("com.unselected.app"))
    }

    @Test
    fun fastScriptDetection_recognizesDistinctScriptsInstantly() {
        assertEquals("ja", TranslationEngine.detectByScriptFast("こんにちは世界"))
        assertEquals("ko", TranslationEngine.detectByScriptFast("안녕하세요"))
        assertEquals("zh", TranslationEngine.detectByScriptFast("你好世界"))
        assertEquals("km", TranslationEngine.detectByScriptFast("សួស្តីពិភពលោក"))
        assertEquals("lo", TranslationEngine.detectByScriptFast("ສະບາຍດີ"))
        assertEquals("my", TranslationEngine.detectByScriptFast("မင်္ဂလာပါ"))
        assertEquals("th", TranslationEngine.detectByScriptFast("สวัสดีครับ"))
        assertEquals("vi", TranslationEngine.detectByScriptFast("Xin chào thế giới"))
        assertEquals("he", TranslationEngine.detectByScriptFast("שלום עולם"))
        assertEquals("ka", TranslationEngine.detectByScriptFast("გამარჯობა"))
        assertEquals("hy", TranslationEngine.detectByScriptFast("Բարև աշխարհ"))
        assertEquals("ta", TranslationEngine.detectByScriptFast("வணக்கம்"))
        // Shared scripts (Latin, Cyrillic, Arabic) delegate to Language ID / Google auto-detect
        assertNull(TranslationEngine.detectByScriptFast("Hello world"))
        assertNull(TranslationEngine.detectByScriptFast("Привет мир"))
    }

    @Test
    fun languageCatalog_hasFullGoogleTranslateCoverageAndUniqueCodes() {
        val allTargets = SupportedLanguages.TARGET_LANGUAGES
        assertTrue("Expected >= 240 Google Translate languages, got ${allTargets.size}", allTargets.size >= 240)

        // Ensure zero duplicate language codes
        val uniqueCodes = allTargets.map { it.code }.toSet()
        assertEquals(allTargets.size, uniqueCodes.size)

        // Ensure all 59 ML Kit offline languages are represented
        assertEquals(59, SupportedLanguages.OFFLINE_LANGUAGES.size)

        // Verify extended Google Translate languages & Traditional Chinese locale resolution
        assertTrue(SupportedLanguages.isSupportedLanguageCode("km"))
        assertTrue(SupportedLanguages.isSupportedLanguageCode("lo"))
        assertTrue(SupportedLanguages.isSupportedLanguageCode("my"))
        assertTrue(SupportedLanguages.isSupportedLanguageCode("zh-TW"))
        assertTrue(SupportedLanguages.isSupportedLanguageCode("yue"))
        assertTrue(SupportedLanguages.isSupportedLanguageCode("mn"))
        assertTrue(SupportedLanguages.isSupportedLanguageCode("sr"))
        assertTrue(SupportedLanguages.isSupportedLanguageCode("tet"))
        assertTrue(SupportedLanguages.isSupportedLanguageCode("ban"))
        assertEquals("zh-TW", SupportedLanguages.detectDeviceLanguageCode(Locale.TRADITIONAL_CHINESE))
        assertEquals("zh-CN", SupportedLanguages.toGoogleTranslateParam("zh"))
        assertEquals("zh-TW", SupportedLanguages.toGoogleTranslateParam("zh-TW"))
    }

    @Test
    fun appConfigsJsonRoundTrip_preservesPerAppLanguages() {
        val input = mapOf(
            "com.zing.zalo" to AppTranslationConfig(
                packageName = "com.zing.zalo",
                enabled = true,
                sourceLanguage = "km",
                targetLanguage = "vi",
                bidirectionalMode = BidirectionalMode.FORCE_ON
            )
        )
        val encoded = AppPreferencesRepository.encodeAppConfigs(input)
        val decoded = AppPreferencesRepository.decodeAppConfigs(encoded)
        assertEquals(input, decoded)
    }

    @Test
    fun languageSearch_supportsDiacriticInsensitiveVietnameseAndIsoQueries() {
        val all = SupportedLanguages.TARGET_LANGUAGES
        assertTrue(SupportedLanguages.filterLanguages(all, "khmer").any { it.code == "km" })
        assertTrue(SupportedLanguages.filterLanguages(all, "lao").any { it.code == "lo" })
        assertTrue(SupportedLanguages.filterLanguages(all, "campuchia").any { it.code == "km" })
        assertTrue(SupportedLanguages.filterLanguages(all, "phon the").any { it.code == "zh-TW" })
        assertTrue(SupportedLanguages.filterLanguages(all, "han").any { it.code == "ko" })
        assertTrue(SupportedLanguages.filterLanguages(all, "vi", onlyOffline = true).any { it.code == "vi" })
        assertFalse(SupportedLanguages.filterLanguages(all, "khmer", onlyOffline = true).any { it.code == "km" })
    }

    @Test
    fun googleOnlineTranslator_parsesClients5AndGtxResponsesAndPacksBatchesCleanly() {
        // Test clients5 auto-detect multi-q array response
        val clients5AutoJson = """[["Im lặng","ru"],["Thất bại y tế","zh-CN"],["Xin chào","en"]]"""
        val autoParsed = GoogleOnlineTranslator.parseClients5Response(clients5AutoJson, explicitSourceLang = null)
        assertEquals(3, autoParsed.size)
        assertEquals("Im lặng", autoParsed[0]?.translatedText)
        assertEquals("ru", autoParsed[0]?.detectedSourceLang)
        assertEquals("Thất bại y tế", autoParsed[1]?.translatedText)
        assertEquals("zh", autoParsed[1]?.detectedSourceLang)

        // Test clients5 explicit source string array response
        val clients5ExplicitJson = """["Thất bại y tế","Chương phụ: Lucius"]"""
        val explicitParsed = GoogleOnlineTranslator.parseClients5Response(clients5ExplicitJson, explicitSourceLang = "zh-CN")
        assertEquals(2, explicitParsed.size)
        assertEquals("Chương phụ: Lucius", explicitParsed[1]?.translatedText)
        assertEquals("zh", explicitParsed[1]?.detectedSourceLang)

        // Test fallback gtx response
        val sampleJson = """[[["Xin chào thế giới","Hello world",null,null,10],[" Hôm nay thật đẹp"," Today is nice",null,null,10]],null,"en"]"""
        val parsed = GoogleOnlineTranslator.parseGtxResponse(sampleJson)
        assertEquals("Xin chào thế giới Hôm nay thật đẹp", parsed?.translatedText)
        assertEquals("en", parsed?.detectedSourceLang)

        // Test batch packing (24 items per single POST)
        val batches = GoogleOnlineTranslator.packBatches((1..50).map { "Item $it" })
        assertEquals(3, batches.size)
        assertEquals(24, batches[0].size)
        assertEquals(24, batches[1].size)
        assertEquals(2, batches[2].size)
    }

    @Test
    fun versionComparator_comparesSemverTagsAccurately() {
        assertTrue(VersionComparator.isNewer("v1.0.1", "1.0.0"))
        assertTrue(VersionComparator.isNewer("v1.2.0", "1.1.9"))
        assertTrue(VersionComparator.isNewer("2.0.0", "v1.9.9"))
        assertTrue(VersionComparator.isNewer("1.1.10", "1.1.2"))
        assertTrue(VersionComparator.isNewer("1.0.0", "1.0.0-beta1"))
        assertFalse(VersionComparator.isNewer("v1.0.0", "1.0.0"))
        assertFalse(VersionComparator.isNewer("v0.9.9", "1.0.0"))
        assertFalse(VersionComparator.isNewer("1.0.0-beta1", "1.0.0"))
    }

    @Test
    fun appUpdateManager_parsesGitHubReleaseJsonAndPrefersReleaseApk() {
        val sampleReleaseJson = """
            {
              "tag_name": "v1.2.0",
              "name": "VeloTrans v1.2.0",
              "body": "- Tăng tốc độ dịch thêm 20%\n- Sửa lỗi overlay trên Android 15",
              "published_at": "2026-12-30T08:00:00Z",
              "html_url": "https://github.com/doanlongarx/velotrans-screen-translate/releases/tag/v1.2.0",
              "assets": [
                {
                  "name": "VeloTrans-v1.2.0-debug.apk",
                  "size": 120000000,
                  "browser_download_url": "https://example.com/debug.apk"
                },
                {
                  "name": "VeloTrans-v1.2.0.apk",
                  "size": 118500000,
                  "browser_download_url": "https://example.com/release.apk"
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdateManager.parseReleaseJson(sampleReleaseJson)
        assertEquals("v1.2.0", release?.tagName)
        assertEquals("1.2.0", release?.versionName)
        assertEquals("2026-12-30", release?.publishedAt)
        assertEquals("https://example.com/release.apk", release?.apkDownloadUrl)
        assertEquals("VeloTrans-v1.2.0.apk", release?.apkFileName)
        assertEquals(118500000L, release?.apkSizeBytes)
    }

    @Test
    fun marqueeAnimator_pausesAtStartScrollsSmoothlyAndLoopsSeamlessly() {
        val cyclePx = 400f
        val speed = 100f // 100 px/sec => 4000ms scroll + 1000ms pause = 5000ms period
        val pause = 1000L

        // During initial pause: stays strictly at 0
        assertEquals(0f, MarqueeAnimator.computeOffset(0L, cyclePx, speed, pause), 0.01f)
        assertEquals(0f, MarqueeAnimator.computeOffset(900L, cyclePx, speed, pause), 0.01f)

        // Halfway through scroll (1000ms pause + 2000ms scroll): offset = 200px
        assertEquals(200f, MarqueeAnimator.computeOffset(3000L, cyclePx, speed, pause), 0.5f)

        // Next cycle start (5000ms..5800ms): cleanly back at 0 pause
        assertEquals(0f, MarqueeAnimator.computeOffset(5500L, cyclePx, speed, pause), 0.01f)
    }

    @Test
    fun excludedLanguages_combinesUserExcludedAndEffectiveTargetCleanly() {
        val settings = GlobalSettings(
            targetLanguage = "vi",
            excludedLanguages = setOf("en", "zh-CN", "fr"),
            autoSuggestForeignApps = true
        )
        val effGlobal = settings.getEffectiveExcludedLanguages(null)
        assertTrue("vi" in effGlobal)
        assertTrue("en" in effGlobal)
        assertTrue("zh" in effGlobal)
        assertTrue("fr" in effGlobal)
        assertFalse("ja" in effGlobal)
        assertFalse("ko" in effGlobal)

        val engineExcluded = TranslationEngine.buildEffectiveExcludedSet(setOf("en", "zh-TW"), "vi")
        assertTrue("vi" in engineExcluded)
        assertTrue("en" in engineExcluded)
        assertTrue("zh-TW" in engineExcluded)
        assertFalse("ru" in engineExcluded)
    }
}
