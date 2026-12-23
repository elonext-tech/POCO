package com.elonext.poco.engine.platform

import android.app.ActivityManager
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Debug
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.storage.StorageManager
import android.view.Display
import com.elonext.poco.core.capabilities.Capability
import com.elonext.poco.core.capabilities.CapabilityCategory
import com.elonext.poco.core.contracts.BackgroundState
import com.elonext.poco.core.contracts.BackgroundStateProvider
import com.elonext.poco.core.contracts.BuildInfo
import com.elonext.poco.core.contracts.CatalogSource
import com.elonext.poco.core.contracts.Confidence
import com.elonext.poco.core.contracts.DeviceProvider
import com.elonext.poco.core.contracts.DisplayProfile
import com.elonext.poco.core.contracts.Fact
import com.elonext.poco.core.contracts.FactState
import com.elonext.poco.core.contracts.HardwareProvider
import com.elonext.poco.core.contracts.MemoryProvider
import com.elonext.poco.core.contracts.MemoryReading
import com.elonext.poco.core.contracts.PackageInfoProvider
import com.elonext.poco.core.contracts.PublicProperty
import com.elonext.poco.core.contracts.StorageProvider
import com.elonext.poco.core.contracts.StorageReading
import com.elonext.poco.core.system.EnginePermission
import com.elonext.poco.core.system.PermissionProvider
import com.elonext.poco.core.system.PermissionStatus
import com.elonext.poco.engine.nativelayer.NativeBridge
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Lê somente campos públicos de Build. Build.getSerial() e identificadores pessoais nunca são usados. */
internal class AndroidDeviceProvider(
    private val hostRevision: () -> String = { "" },
    private val property: (String) -> String? = { if (NativeBridge.available) NativeBridge.nProperty(it) else null },
) : DeviceProvider {
    override fun read(): BuildInfo = BuildInfo(
        brand = Build.BRAND.orEmpty(), manufacturer = Build.MANUFACTURER.orEmpty(), model = Build.MODEL.orEmpty(),
        device = Build.DEVICE.orEmpty(), product = Build.PRODUCT.orEmpty(), hardware = Build.HARDWARE.orEmpty(),
        board = Build.BOARD.orEmpty(),
        socModel = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else null,
        socManufacturer = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else null,
        tags = Build.TAGS.orEmpty(), type = Build.TYPE.orEmpty(), incremental = Build.VERSION.INCREMENTAL.orEmpty(),
        display = Build.DISPLAY.orEmpty(), fingerprint = Build.FINGERPRINT.orEmpty(), release = Build.VERSION.RELEASE.orEmpty(),
        sdkInt = Build.VERSION.SDK_INT, previewSdk = Build.VERSION.PREVIEW_SDK_INT, abis = Build.SUPPORTED_ABIS.orEmpty().toList(),
        hostRevision = hostRevision(),
        properties = PublicProperty.ALL.mapNotNull { name -> property(name)?.trim()?.takeIf { it.isNotEmpty() }?.let { name to it } }.toMap(),
    )
}

internal class AndroidMemoryProvider(
    private val context: Context,
    private val meminfo: File = File("/proc/meminfo"),
) : MemoryProvider {
    override fun read(): MemoryReading {
        val manager = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        val process = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        return MemoryReading(
            totalBytes = info.totalMem, availableBytes = info.availMem, thresholdBytes = info.threshold, lowMemory = info.lowMemory,
            advertisedBytes = if (Build.VERSION.SDK_INT >= 34) info.advertisedMem else null,
            memoryClassMb = manager.memoryClass, largeMemoryClassMb = manager.largeMemoryClass, lowRamDevice = manager.isLowRamDevice,
            processPssKb = process.totalPss, swapTotalBytes = swapTotal(),
            extensionEnabled = extension(),
        )
    }

    private fun extension(): Boolean? =
        when (if (NativeBridge.available) NativeBridge.nProperty(PublicProperty.MEMORY_EXTENSION) else null) {
            "1", "true" -> true
            "0", "false" -> false
            else -> null
        }

    /** Leitura comum de /proc; se a política do sistema negar, o swap fica desconhecido. */
    private fun swapTotal(): Long? = try {
        meminfo.useLines { lines ->
            lines.firstOrNull { it.startsWith("SwapTotal:") }?.filter(Char::isDigit)?.toLongOrNull()?.times(1024)
        }
    } catch (_: IOException) {
        null
    }
}

internal class AndroidStorageProvider(private val context: Context) : StorageProvider {
    override fun read(): StorageReading {
        val dir = context.filesDir
        val stat = StatFs(dir.path)
        val manager = context.getSystemService(StorageManager::class.java)
        val uuid = attempt { manager.getUuidForPath(dir) }
        return StorageReading(
            totalBytes = stat.totalBytes, freeBytes = stat.availableBytes,
            allocatableBytes = uuid?.let { attempt { manager.getAllocatableBytes(it) } },
            cacheBytes = uuid?.let { attempt { manager.getCacheSizeBytes(it) } },
            cacheQuotaBytes = uuid?.let { attempt { manager.getCacheQuotaBytes(it) } },
            privateWritable = canWrite(),
            externalState = Environment.getExternalStorageState(),
            scopedStorage = Build.VERSION.SDK_INT >= 29 && !Environment.isExternalStorageLegacy(),
        )
    }

    /** O serviço de armazenamento pode falhar por E/S, política ou volume ausente; o dado fica desconhecido. */
    private fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    /** Grava, relê e apaga um arquivo próprio de 4 bytes no cache privado. */
    private fun canWrite(): Boolean {
        val probe = File(context.cacheDir, "poco-write-probe")
        return try {
            probe.writeBytes(PROBE)
            probe.readBytes().contentEquals(PROBE)
        } catch (_: IOException) {
            false
        } finally {
            probe.delete()
        }
    }

    private companion object {
        val PROBE = byteArrayOf(0x50, 0x4f, 0x43, 0x4f)
    }
}

/** ABIs realmente presentes no pacote instalado (base e splits). */
internal class ApkAbiProvider(private val context: Context) : PackageInfoProvider {
    override fun packagedAbis(): List<String> {
        val info = context.applicationInfo
        val archives = listOfNotNull(info.sourceDir) + info.splitSourceDirs.orEmpty()
        return archives.flatMap { path ->
            ZipFile(path).use { zip -> zip.entries().asSequence().mapNotNull { ENTRY.matchEntire(it.name)?.groupValues?.get(1) }.toList() }
        }.distinct()
    }

    private companion object {
        val ENTRY = Regex("lib/([^/]+)/libpoco_engine\\.so")
    }
}

internal class AndroidPermissionProvider(private val context: Context) : PermissionProvider {
    private val declared: Set<String> by lazy {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet()
    }

    override fun status(permission: EnginePermission): PermissionStatus = when {
        permission.manifestName !in declared -> PermissionStatus.NOT_DECLARED
        permission == EnginePermission.OVERLAY -> of(android.provider.Settings.canDrawOverlays(context))
        permission == EnginePermission.IGNORE_BATTERY ->
            of(context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName))
        permission == EnginePermission.EXACT_ALARM ->
            if (Build.VERSION.SDK_INT >= 31) of(context.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms())
            else PermissionStatus.NOT_APPLICABLE
        else -> of(context.checkSelfPermission(permission.manifestName) == PackageManager.PERMISSION_GRANTED)
    }

    private fun of(granted: Boolean) = if (granted) PermissionStatus.GRANTED else PermissionStatus.DENIED
}

internal class AndroidBackgroundStateProvider(private val context: Context) : BackgroundStateProvider {
    override fun read(): BackgroundState {
        val power = context.getSystemService(PowerManager::class.java)
        val modern = Build.VERSION.SDK_INT >= 28
        return BackgroundState(
            ignoringBatteryOptimizations = power.isIgnoringBatteryOptimizations(context.packageName),
            backgroundRestricted = if (modern) context.getSystemService(ActivityManager::class.java).isBackgroundRestricted else null,
            standbyBucket = if (modern) context.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket else null,
            powerSaveMode = power.isPowerSaveMode,
            notificationsEnabled = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
        )
    }
}

internal class AssetCatalogSource(private val context: Context) : CatalogSource {
    override fun readCatalog(): ByteArray = context.assets.open("poco/poco-catalog.json").use { it.readBytes() }
    override fun readChecksum(): String = context.assets.open("poco/poco-catalog.sha256").use { it.readBytes().decodeToString() }
}

/** Tela e periféricos. Câmeras e microfones são apenas enumerados: nada é aberto e nenhuma permissão é pedida. */
internal class AndroidHardwareProvider(private val context: Context) : HardwareProvider {
    private val packages: PackageManager get() = context.packageManager

    override fun display(): DisplayProfile {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val mode = display?.mode
        return DisplayProfile(
            widthPx = Fact.ofNullable(mode?.physicalWidth?.takeIf { it > 0 }, "Display.Mode"),
            heightPx = Fact.ofNullable(mode?.physicalHeight?.takeIf { it > 0 }, "Display.Mode"),
            densityDpi = Fact.ofNullable(context.resources.configuration.densityDpi.takeIf { it > 0 }, "Configuration.densityDpi"),
            refreshRatesHz = Fact.ofNullable(display?.supportedModes?.map { it.refreshRate }?.distinct()?.sorted()?.takeIf { it.isNotEmpty() }, "Display.supportedModes"),
        )
    }

    override fun peripherals(): List<Capability> = features() + audio() + cameras() + sensors()

    private fun features(): List<Capability> = FEATURES.map { f ->
        val present = packages.hasSystemFeature(f.name)
        capability(f.id, f.title, f.category, if (present) FactState.DETECTED else FactState.UNAVAILABLE, "PackageManager ${f.name}")
    }

    private fun audio(): List<Capability> {
        val manager = context.getSystemService(AudioManager::class.java)
        val inputs = manager.getDevices(AudioManager.GET_DEVICES_INPUTS).count { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        val speakers = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).count { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        val rate = manager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
        return listOf(
            capability("audio.microphone", "Microfone interno", CapabilityCategory.AUDIO, if (inputs > 0) FactState.DETECTED else FactState.UNKNOWN, "AudioManager", "$inputs dispositivo(s)"),
            capability("audio.speaker", "Alto-falante", CapabilityCategory.AUDIO, if (speakers > 0) FactState.DETECTED else FactState.UNKNOWN, "AudioManager", "$speakers dispositivo(s)"),
            capability("audio.output-rate", "Taxa de saída", CapabilityCategory.AUDIO, if (rate != null) FactState.DETECTED else FactState.UNKNOWN, "AudioManager", rate?.let { "$it Hz" }.orEmpty()),
        )
    }

    private fun cameras(): List<Capability> {
        val manager = context.getSystemService(CameraManager::class.java)
        val ids = try {
            manager.cameraIdList
        } catch (e: CameraAccessException) {
            return listOf(capability("camera.list", "Câmeras", CapabilityCategory.CAMERA, FactState.ERROR, "CameraManager", "motivo ${e.reason}"))
        }
        val list = capability("camera.list", "Câmeras", CapabilityCategory.CAMERA, if (ids.isEmpty()) FactState.UNAVAILABLE else FactState.DETECTED, "CameraManager", "${ids.size} câmera(s)")
        return listOf(list) + ids.mapIndexed { index, id ->
            val traits = try {
                manager.getCameraCharacteristics(id)
            } catch (_: CameraAccessException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            val facing = when (traits?.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_FRONT -> "frontal"
                CameraCharacteristics.LENS_FACING_BACK -> "traseira"
                CameraCharacteristics.LENS_FACING_EXTERNAL -> "externa"
                else -> "posição desconhecida"
            }
            val size = traits?.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
            capability("camera.$index", "Câmera $index", CapabilityCategory.CAMERA, if (traits == null) FactState.UNKNOWN else FactState.DETECTED, "CameraCharacteristics", listOfNotNull(facing, size?.toString()).joinToString())
        }
    }

    private fun sensors(): List<Capability> {
        val manager = context.getSystemService(SensorManager::class.java)
        return SENSORS.map { (type, id, title) ->
            val sensor = manager.getDefaultSensor(type)
            capability("sensor.$id", title, CapabilityCategory.SENSOR, if (sensor != null) FactState.DETECTED else FactState.UNAVAILABLE, "SensorManager", sensor?.name.orEmpty())
        }
    }

    private fun capability(id: String, name: String, category: CapabilityCategory, state: FactState, source: String, evidence: String = "") = Capability(
        id, name, category, state, source, if (state.carriesValue) Confidence.HIGH else Confidence.NONE, evidence = evidence,
    )

    private class Feature(val name: String, val id: String, val title: String, val category: CapabilityCategory)

    private companion object {
        val FEATURES = listOf(
            Feature(PackageManager.FEATURE_BLUETOOTH, "bluetooth.classic", "Bluetooth", CapabilityCategory.CONNECTIVITY),
            Feature(PackageManager.FEATURE_BLUETOOTH_LE, "bluetooth.le", "Bluetooth LE", CapabilityCategory.CONNECTIVITY),
            Feature(PackageManager.FEATURE_WIFI, "wifi", "Wi-Fi", CapabilityCategory.CONNECTIVITY),
            Feature(PackageManager.FEATURE_NFC, "nfc", "NFC", CapabilityCategory.CONNECTIVITY),
            Feature(PackageManager.FEATURE_TELEPHONY, "telephony", "Telefonia", CapabilityCategory.CONNECTIVITY),
            Feature(PackageManager.FEATURE_CONSUMER_IR, "infrared", "Infravermelho", CapabilityCategory.CONNECTIVITY),
            Feature(PackageManager.FEATURE_USB_HOST, "usb.host", "USB host", CapabilityCategory.CONNECTIVITY),
            Feature(PackageManager.FEATURE_FINGERPRINT, "fingerprint", "Leitor digital", CapabilityCategory.SENSOR),
            Feature(PackageManager.FEATURE_CAMERA_FLASH, "camera.flash", "Flash", CapabilityCategory.CAMERA),
            Feature(PackageManager.FEATURE_MICROPHONE, "audio.microphone-feature", "Microfone anunciado", CapabilityCategory.AUDIO),
            Feature(PackageManager.FEATURE_AUDIO_LOW_LATENCY, "audio.low-latency", "Áudio de baixa latência", CapabilityCategory.AUDIO),
            Feature(PackageManager.FEATURE_AUDIO_PRO, "audio.pro", "Áudio profissional", CapabilityCategory.AUDIO),
            Feature("android.hardware.hardware_keystore", "keystore.hardware", "Keystore em hardware", CapabilityCategory.SYSTEM),
            Feature(PackageManager.FEATURE_STRONGBOX_KEYSTORE, "keystore.strongbox", "StrongBox", CapabilityCategory.SYSTEM),
        )
        val SENSORS = listOf(
            Triple(Sensor.TYPE_ACCELEROMETER, "accelerometer", "Acelerômetro"),
            Triple(Sensor.TYPE_GYROSCOPE, "gyroscope", "Giroscópio"),
            Triple(Sensor.TYPE_MAGNETIC_FIELD, "magnetometer", "Magnetômetro"),
            Triple(Sensor.TYPE_LIGHT, "light", "Luminosidade"),
            Triple(Sensor.TYPE_PROXIMITY, "proximity", "Proximidade"),
            Triple(Sensor.TYPE_PRESSURE, "pressure", "Barômetro"),
            Triple(Sensor.TYPE_ROTATION_VECTOR, "rotation", "Vetor de rotação"),
            Triple(Sensor.TYPE_STEP_COUNTER, "step-counter", "Contador de passos"),
            Triple(Sensor.TYPE_SIGNIFICANT_MOTION, "significant-motion", "Movimento significativo"),
        )
    }
}
