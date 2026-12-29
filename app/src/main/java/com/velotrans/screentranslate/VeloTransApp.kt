package com.velotrans.screentranslate

import android.app.Application
import com.velotrans.screentranslate.data.AppPreferencesRepository
import com.velotrans.screentranslate.engine.TranslationEngine
import com.velotrans.screentranslate.service.AccessibilityAutoRestore
import com.velotrans.screentranslate.service.TranslationNotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class VeloTransApp : Application() {

    lateinit var prefsRepository: AppPreferencesRepository
        private set

    lateinit var translationEngine: TranslationEngine
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefsRepository = AppPreferencesRepository(this)
        translationEngine = TranslationEngine()

        TranslationNotificationManager.ensureNotificationChannel(this)
        AccessibilityAutoRestore.restoreIfNeeded(this, fromPackageReplacedOrBoot = false)

        // Warm up downloaded ML Kit model index in background for instant zero-delay readiness
        appScope.launch {
            translationEngine.refreshDownloadedModels()
        }
    }

    companion object {
        @Volatile
        lateinit var instance: VeloTransApp
            private set
    }
}
