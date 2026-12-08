package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.model.AppLanguage
import com.example.core.model.InferenceConfig
import com.example.core.model.InferenceMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "my_ai_prefs")

data class UserSettings(
    val language: AppLanguage = AppLanguage.ENGLISH,
    val inferenceMode: InferenceMode = InferenceMode.LOCAL,
    val activeModelId: String? = null,
    val activeConversationId: String? = null,
    val inferenceConfig: InferenceConfig = InferenceConfig(),
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("app_language")
        val MODE = stringPreferencesKey("inference_mode")
        val ACTIVE_MODEL_ID = stringPreferencesKey("active_model_id")
        val ACTIVE_CONVERSATION_ID = stringPreferencesKey("active_conversation_id")
        val CONTEXT_OVERRIDE = intPreferencesKey("context_override")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val MAX_TOKENS = intPreferencesKey("max_tokens")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        val language = runCatching {
            AppLanguage.valueOf(prefs[Keys.LANGUAGE] ?: AppLanguage.ENGLISH.name)
        }.getOrDefault(AppLanguage.ENGLISH)

        val mode = runCatching {
            InferenceMode.valueOf(prefs[Keys.MODE] ?: InferenceMode.LOCAL.name)
        }.getOrDefault(InferenceMode.LOCAL)

        val defaultConfig = InferenceConfig()
        val config = InferenceConfig(
            contextSizeOverride = prefs[Keys.CONTEXT_OVERRIDE] ?: defaultConfig.contextSizeOverride,
            temperature = prefs[Keys.TEMPERATURE] ?: defaultConfig.temperature,
            maxTokens = prefs[Keys.MAX_TOKENS] ?: defaultConfig.maxTokens,
            systemPrompt = prefs[Keys.SYSTEM_PROMPT] ?: defaultConfig.systemPrompt,
        )

        UserSettings(
            language = language,
            inferenceMode = mode,
            activeModelId = prefs[Keys.ACTIVE_MODEL_ID],
            activeConversationId = prefs[Keys.ACTIVE_CONVERSATION_ID],
            inferenceConfig = config,
        )
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.dataStore.edit { it[Keys.LANGUAGE] = language.name }
    }

    suspend fun setInferenceMode(mode: InferenceMode) {
        context.dataStore.edit { it[Keys.MODE] = mode.name }
    }

    suspend fun setActiveModelId(modelId: String?) {
        context.dataStore.edit {
            if (modelId == null) it.remove(Keys.ACTIVE_MODEL_ID) else it[Keys.ACTIVE_MODEL_ID] = modelId
        }
    }

    suspend fun setActiveConversationId(conversationId: String?) {
        context.dataStore.edit {
            if (conversationId == null) it.remove(Keys.ACTIVE_CONVERSATION_ID)
            else it[Keys.ACTIVE_CONVERSATION_ID] = conversationId
        }
    }

    suspend fun updateInferenceConfig(config: InferenceConfig) {
        context.dataStore.edit {
            it[Keys.CONTEXT_OVERRIDE] = config.contextSizeOverride
            it[Keys.TEMPERATURE] = config.temperature
            it[Keys.MAX_TOKENS] = config.maxTokens
            it[Keys.SYSTEM_PROMPT] = config.systemPrompt
        }
    }
}
