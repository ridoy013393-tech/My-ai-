package com.example.di

import android.content.Context
import com.example.core.memory.DeviceMemoryMonitor
import com.example.core.storage.ModelStorageManager
import com.example.data.local.AppDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.HybridAiRepository
import com.example.engine.CloudAiEngine
import com.example.engine.LocalLlamaEngine
import com.example.engine.PlaceholderCloudAiEngine

/**
 * Simple manual dependency container scoped to application context.
 */
class MyAiContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: AppDatabase by lazy { AppDatabase.getInstance(appContext) }
    val memoryMonitor: DeviceMemoryMonitor by lazy { DeviceMemoryMonitor(appContext) }
    val storageManager: ModelStorageManager by lazy { ModelStorageManager(appContext) }
    val preferencesRepository: UserPreferencesRepository by lazy { UserPreferencesRepository(appContext) }
    val localLlamaEngine: LocalLlamaEngine by lazy { LocalLlamaEngine() }
    val cloudAiEngine: CloudAiEngine by lazy { PlaceholderCloudAiEngine() }

    val repository: HybridAiRepository by lazy {
        HybridAiRepository(
            modelDao = database.modelDao(),
            chatDao = database.chatDao(),
            storageManager = storageManager,
            memoryMonitor = memoryMonitor,
            localEngine = localLlamaEngine,
            cloudEngine = cloudAiEngine,
            preferences = preferencesRepository,
        )
    }
}
