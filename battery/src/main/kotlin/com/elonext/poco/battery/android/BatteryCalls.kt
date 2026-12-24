package com.elonext.poco.battery.android

import android.annotation.TargetApi
import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager

/** Chamadas diretas ao Android, separadas para que as falhas do fabricante possam ser testadas. */
internal interface BatteryCalls {
    /** Aviso fixo do sistema: consultar não registra receptor. */
    fun sticky(context: Context): Intent?
    fun property(manager: BatteryManager, id: Int): Long
    @TargetApi(28) fun chargeRemainingMs(manager: BatteryManager): Long
    fun register(context: Context, receiver: BroadcastReceiver, filter: IntentFilter)
    fun unregister(context: Context, receiver: BroadcastReceiver)
    fun powerSave(power: PowerManager): Boolean
    fun deviceIdle(power: PowerManager): Boolean
    @TargetApi(33) fun lightIdle(power: PowerManager): Boolean
    fun ignoringOptimizations(power: PowerManager, packageName: String): Boolean
    @TargetApi(31) fun dischargeRemainingMs(power: PowerManager): Long?
    /** Classe do próprio aplicativo; consultar a de outros exigiria permissão. */
    @TargetApi(28) fun bucket(usage: UsageStatsManager): Int
    @TargetApi(28) fun backgroundRestricted(manager: ActivityManager): Boolean

    object System : BatteryCalls {
        override fun sticky(context: Context): Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        override fun property(manager: BatteryManager, id: Int) = manager.getLongProperty(id)
        @TargetApi(28) override fun chargeRemainingMs(manager: BatteryManager) = manager.computeChargeTimeRemaining()
        override fun register(context: Context, receiver: BroadcastReceiver, filter: IntentFilter) {
            // Somente transmissões protegidas do sistema.
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(receiver, filter)
        }
        override fun unregister(context: Context, receiver: BroadcastReceiver) = context.unregisterReceiver(receiver)
        override fun powerSave(power: PowerManager) = power.isPowerSaveMode
        override fun deviceIdle(power: PowerManager) = power.isDeviceIdleMode
        @TargetApi(33) override fun lightIdle(power: PowerManager) = power.isDeviceLightIdleMode
        override fun ignoringOptimizations(power: PowerManager, packageName: String) = power.isIgnoringBatteryOptimizations(packageName)
        @TargetApi(31) override fun dischargeRemainingMs(power: PowerManager) = power.batteryDischargePrediction?.toMillis()
        @TargetApi(28) override fun bucket(usage: UsageStatsManager) = usage.appStandbyBucket
        @TargetApi(28) override fun backgroundRestricted(manager: ActivityManager) = manager.isBackgroundRestricted
    }
}
