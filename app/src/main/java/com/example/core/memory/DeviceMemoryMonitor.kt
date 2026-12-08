package com.example.core.memory

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import com.example.core.model.DeviceMemorySnapshot
import com.example.core.model.MemoryPressureLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Monitors live device RAM via ActivityManager and Android ComponentCallbacks2 trim events.
 * Enforces conservative defaults on 3GB RAM Android 12+ devices and triggers graceful OOM recovery.
 */
class DeviceMemoryMonitor(
    private val context: Context,
) : ComponentCallbacks2 {

    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _memorySnapshot = MutableStateFlow(captureSnapshot())
    val memorySnapshot: StateFlow<DeviceMemorySnapshot> = _memorySnapshot.asStateFlow()

    private val _criticalMemoryEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val criticalMemoryEvents: SharedFlow<String> = _criticalMemoryEvents.asSharedFlow()

    init {
        context.applicationContext.registerComponentCallbacks(this)
        scope.launch {
            while (isActive) {
                _memorySnapshot.value = captureSnapshot()
                delay(2500L)
            }
        }
    }

    fun refreshNow(): DeviceMemorySnapshot {
        val snap = captureSnapshot()
        _memorySnapshot.value = snap
        return snap
    }

    fun captureSnapshot(): DeviceMemorySnapshot {
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)

        val totalMb = (info.totalMem / (1024L * 1024L)).coerceAtLeast(1024L)
        val availMb = (info.availMem / (1024L * 1024L)).coerceAtLeast(0L)
        val thresholdMb = (info.threshold / (1024L * 1024L)).coerceAtLeast(128L)
        val isLowRam = activityManager.isLowRamDevice || totalMb <= 3584L

        val pressure = when {
            info.lowMemory || availMb <= thresholdMb + 120L -> MemoryPressureLevel.CRITICAL
            availMb <= thresholdMb + 380L || (isLowRam && availMb < 950L) -> MemoryPressureLevel.MODERATE
            else -> MemoryPressureLevel.NORMAL
        }

        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
        val threads = when {
            isLowRam -> minOf(4, maxOf(2, cores / 2))
            else -> minOf(6, maxOf(2, cores - 2))
        }

        val contextSize = when {
            pressure == MemoryPressureLevel.CRITICAL -> 512
            isLowRam -> 512
            availMb < 1600L -> 1024
            else -> 2048
        }

        val batchSize = if (isLowRam) 128 else 256

        return DeviceMemorySnapshot(
            totalRamMb = totalMb,
            availableRamMb = availMb,
            lowMemoryThresholdMb = thresholdMb,
            isLowMemoryFlag = info.lowMemory,
            isLowRamDevice = isLowRam,
            recommendedContextSize = contextSize,
            recommendedThreads = threads,
            recommendedBatchSize = batchSize,
            pressureLevel = pressure,
        )
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        val snap = refreshNow()
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        ) {
            _criticalMemoryEvents.tryEmit(
                "System reported critical memory pressure (${snap.availableRamMb} MB free). Model unloaded to prevent crash."
            )
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        val snap = refreshNow()
        _criticalMemoryEvents.tryEmit(
            "Low memory warning from Android (${snap.availableRamMb} MB free). Freed local model memory."
        )
    }

    fun release() {
        runCatching { context.applicationContext.unregisterComponentCallbacks(this) }
    }
}
