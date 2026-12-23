package com.elonext.poco.memory.android

import android.annotation.TargetApi
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Debug
import java.io.File

/** Chamadas diretas ao Android e ao /proc, separadas para que as falhas do fabricante possam ser testadas. */
internal interface MemoryCalls {
    fun memoryInfo(manager: ActivityManager): ActivityManager.MemoryInfo
    fun lowRamDevice(manager: ActivityManager): Boolean
    fun memoryClassMb(manager: ActivityManager): Int
    fun nativeAllocated(): Long
    fun debugMemory(): Debug.MemoryInfo

    /** Texto de /proc/[path]. */
    fun proc(path: String): String

    /** O aplicativo está visível agora. */
    fun visible(): Boolean
    fun register(context: Context, callbacks: ComponentCallbacks2)
    fun unregister(context: Context, callbacks: ComponentCallbacks2)
    fun watchScreens(application: Application, callbacks: Application.ActivityLifecycleCallbacks)
    fun unwatchScreens(application: Application, callbacks: Application.ActivityLifecycleCallbacks)
    @TargetApi(30) fun exits(manager: ActivityManager): List<ApplicationExitInfo>
    @TargetApi(30) fun reportsLowMemoryKill(): Boolean

    object System : MemoryCalls {
        override fun memoryInfo(manager: ActivityManager) = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        override fun lowRamDevice(manager: ActivityManager) = manager.isLowRamDevice
        override fun memoryClassMb(manager: ActivityManager) = manager.memoryClass
        override fun nativeAllocated() = Debug.getNativeHeapAllocatedSize()

        // Lê só o próprio processo; ActivityManager.getProcessMemoryInfo devolve valor repetido por minutos desde a API 29.
        override fun debugMemory() = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        override fun proc(path: String) = File("/proc", path).readText()
        override fun visible(): Boolean =
            ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance <=
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE

        override fun register(context: Context, callbacks: ComponentCallbacks2) = context.registerComponentCallbacks(callbacks)
        override fun unregister(context: Context, callbacks: ComponentCallbacks2) = context.unregisterComponentCallbacks(callbacks)
        override fun watchScreens(application: Application, callbacks: Application.ActivityLifecycleCallbacks) =
            application.registerActivityLifecycleCallbacks(callbacks)
        override fun unwatchScreens(application: Application, callbacks: Application.ActivityLifecycleCallbacks) =
            application.unregisterActivityLifecycleCallbacks(callbacks)

        @TargetApi(30) override fun exits(manager: ActivityManager): List<ApplicationExitInfo> =
            manager.getHistoricalProcessExitReasons(null, 0, MAX_EXITS)
        @TargetApi(30) override fun reportsLowMemoryKill() = ActivityManager.isLowMemoryKillReportSupported()

        private const val MAX_EXITS = 16
    }
}
