package com.example.engine

import com.example.core.model.AppLanguage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Abstraction for Hybrid Cloud AI inference.
 * When Firebase AI Logic is provisioned, this interface delegates to Firebase.ai.generativeModel(...).
 */
interface CloudAiEngine {
    val isConfigured: Boolean
    fun streamResponse(
        prompt: String,
        language: AppLanguage,
    ): Flow<CloudStreamEvent>
}

sealed interface CloudStreamEvent {
    data class Token(val accumulatedText: String) : CloudStreamEvent
    data class Completed(val finalText: String) : CloudStreamEvent
    data class Error(val message: String) : CloudStreamEvent
}

/**
 * Fallback placeholder implementation used when Firebase setup was declined by the user.
 * Clearly labels every Cloud Mode output as a sample placeholder requiring Firebase AI Logic.
 */
class PlaceholderCloudAiEngine : CloudAiEngine {
    override val isConfigured: Boolean = false

    override fun streamResponse(
        prompt: String,
        language: AppLanguage,
    ): Flow<CloudStreamEvent> = flow {
        val sampleResponse = when (language) {
            AppLanguage.BENGALI -> buildString {
                append("[ক্লাউড AI প্লেসহোল্ডার উত্তর — Firebase প্রয়োজন]\n\n")
                append("আপনার প্রশ্ন: \"${prompt.take(120)}\"\n\n")
                append("Android অ্যাপে সুরক্ষিত ক্লাউড Gemini চালাতে Firebase AI Logic ও App Check সক্রিয় করতে হবে। সেটআপের সময় Firebase বাতিল করায় এটি একটি নমুনা প্লেসহোল্ডার উত্তর।\n\n")
                append("আসল অফলাইন AI ব্যবহার করতে উপরের টগল থেকে 'লোকাল' মোডে যান এবং একটি GGUF মডেল ইমপোর্ট করুন।")
            }
            AppLanguage.ENGLISH -> buildString {
                append("[Cloud AI Placeholder Response — Firebase Required]\n\n")
                append("Prompt received: \"${prompt.take(120)}\"\n\n")
                append("Secure Cloud Gemini inference in AI Studio Android apps requires Firebase AI Logic and App Check. Because Firebase setup was declined, Cloud Mode is currently returning a clearly labeled placeholder.\n\n")
                append("Switch to Local Mode in the top bar and import a compatible GGUF model for real on-device llama.cpp inference.")
            }
        }

        val words = sampleResponse.split(" ")
        val acc = StringBuilder()
        for ((index, word) in words.withIndex()) {
            if (index > 0) acc.append(' ')
            acc.append(word)
            emit(CloudStreamEvent.Token(acc.toString()))
            delay(18L)
        }
        emit(CloudStreamEvent.Completed(acc.toString()))
    }
}
