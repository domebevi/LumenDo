package dev.odinportal.lumen.privileged

import android.os.Parcel
import android.os.Parcelable
import kotlinx.coroutines.flow.StateFlow

data class ServiceInfo(val uid: Int, val pid: Int, val backend: String, val apiVersion: Int) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(uid)
        dest.writeInt(pid)
        dest.writeString(backend)
        dest.writeInt(apiVersion)
    }

    companion object {
        const val UNKNOWN_ID = -1

        @JvmField
        val CREATOR: Parcelable.Creator<ServiceInfo> = object : Parcelable.Creator<ServiceInfo> {
            override fun createFromParcel(source: Parcel): ServiceInfo = ServiceInfo(
                uid = source.readInt(),
                pid = source.readInt(),
                backend = requireNotNull(source.readString()) { "ServiceInfo.backend is missing" },
                apiVersion = source.readInt(),
            )

            override fun newArray(size: Int): Array<ServiceInfo?> = arrayOfNulls(size)
        }
    }
}

sealed interface PrivilegedState {
    data object NotInstalled : PrivilegedState
    data object NotRunning : PrivilegedState
    data object PermissionRequired : PrivilegedState
    data object Connecting : PrivilegedState
    data class Connected(val info: ServiceInfo) : PrivilegedState
    data class Failed(val reason: String) : PrivilegedState
}

enum class SnapshotKey {
    MIN_REFRESH_RATE,
    PEAK_REFRESH_RATE,
    FAN_MODE,
    PERFORMANCE_MODE,
    CHARGING_SEPARATION,
    DEVICE_IDLE_ENABLED,
    SCREEN_BRIGHTNESS,
}

/** A key absent from [values] was not read; a key mapped to null was read and is unset. */
data class DeviceSnapshot(val values: Map<SnapshotKey, String?>, val capturedAtMillis: Long)

sealed interface SnapshotResult {
    data class Success(val snapshot: DeviceSnapshot) : SnapshotResult
    data class Unavailable(val state: PrivilegedState) : SnapshotResult
    data class Failed(val failure: PrivilegedFailure) : SnapshotResult
}

interface PrivilegedGateway {
    val state: StateFlow<PrivilegedState>
    fun start()
    fun requestPermission()
    suspend fun readSnapshot(): DeviceSnapshot?
    fun stop()

    /** Re-evaluates the backend, retrying from a failed or missing state. Starts it if it was stopped. */
    fun reconnect() {
        stop()
        start()
    }

    suspend fun readSnapshotResult(): SnapshotResult =
        readSnapshot()?.let { SnapshotResult.Success(it) } ?: SnapshotResult.Unavailable(state.value)

    /** Freezes [packageName]'s processes (a game paused behind Lumen). A backend that can't says [FreezeResult.Unavailable]. */
    suspend fun freezeApp(packageName: String): FreezeResult = FreezeResult.Unavailable(state.value)

    suspend fun unfreezeApp(packageName: String): FreezeResult = FreezeResult.Unavailable(state.value)

    /**
     * Whether [freezeApp] stops a game's native child processes too (the PServer root cgroup freezer, ADR-0021), not only
     * its one Android process (`am freeze`). When true, GameNative games can be truly suspended and kept as a background
     * slot; when false they can't and Lumen must not promise it.
     */
    val freezesNativeChildren: Boolean get() = false

    /** The device's accidental-Home protection now; null when it can't be read (no root backend). */
    suspend fun odinHomeProtection(): Boolean? = null

    /** Sets the device's accidental-Home protection; the value now, or null when it can't be set (no root backend). */
    suspend fun setHomeButtonProtection(on: Boolean): Boolean? = null

    /** Quick settings' root controls (the device's PServer only); false or null when there is no root backend. */
    suspend fun setRadio(radio: QuickRadio, on: Boolean): Boolean = false
    suspend fun deviceTuning(): DeviceTuningValues? = null
    suspend fun setPerformanceMode(mode: Int): Boolean = false
    suspend fun setRefreshRate(hz: Int): Boolean = false
    suspend fun setDeviceSwitch(switch: DeviceSwitch, on: Boolean): Boolean = false
    suspend fun setLightBrightness(tenths: Int): Boolean = false
    /** Only the sticks' lights: [DeviceTuningValues.stickLights], [DeviceTuningValues.lightTenths], [DeviceTuningValues.lightRgb]. */
    suspend fun stickLights(): DeviceTuningValues? = deviceTuning()
    /** Plays light frames (0xRRGGBB, both sticks) on the LED drivers as root; the stored light settings are left alone. */
    suspend fun playStickLightFrames(frames: IntArray, enableFirst: Boolean, disableAfter: Boolean): Boolean = false
    suspend fun setDeviceChoice(choice: DeviceChoice, value: Int): Boolean = false
    suspend fun deviceVitals(): DeviceVitals? = null
    suspend fun takeScreenshot(): Boolean = false
    /** The device's frame, CPU, GPU and memory counters now; null when there is no root backend. */
    suspend fun perfSample(): PerfSample? = null
    /** True only when airplane mode reads back as [on]. */
    suspend fun setAirplaneMode(on: Boolean): Boolean = false
    suspend fun airplaneMode(): Boolean? = null
    /** True only when Android's battery saver reads back as [on]. */
    suspend fun setBatterySaver(on: Boolean): Boolean = false
    suspend fun batterySaver(): Boolean? = null
    /** The connected Wi-Fi network's name; null when not connected or it can't be read. */
    suspend fun wifiNetworkName(): String? = null
    /** Asks the device to restart or power off; true means it was asked. */
    suspend fun reboot(): Boolean = false
    suspend fun shutdown(): Boolean = false
    suspend fun setFanMode(mode: Int): Boolean = false
    suspend fun setVibration(tenths: Int): Boolean = false

    /**
     * LumenDo: starts the controller seat (external controllers play as Players 1 to 4). It watches
     * [SEAT_FOLDER] in Lumen's files: it runs while `on` is there and Lumen lives, and writes `state`.
     */
    suspend fun startControllerSeat(): Boolean = false

    /** LumenDo: ends the process [packageName] keeps with no task of its own left; one with a task is never touched. */
    suspend fun endLeftover(packageName: String): LeftoverEnd = LeftoverEnd.UNKNOWN

    /** LumenDo: force stops an emulator between two writes of its shader cache; false when nothing could. */
    suspend fun endKeepingCaches(packageName: String): Boolean = false

    /** LumenDo: deletes [packageName]'s shader cache of the game [titleId] if it crashed loading it; true when deleted. */
    suspend fun clearShaderCache(packageName: String, titleId: Long): Boolean = false

    /** LumenDo: how [packageName]'s process last ended; null when nothing can read it, or it never has. */
    suspend fun lastExit(packageName: String): AppExit? = null

    /**
     * LumenDo: copies the files named in the `list` file of [EMULATOR_FOLDER] in Lumen's files as root ([EmulatorFileCopy]);
     * true when the list was gone through. A file that couldn't be copied shows only in what is there afterwards.
     */
    suspend fun copyEmulatorFiles(): Boolean = false

    /** LumenDo: the core files RetroArch [app] has, to their sizes; null when they can't be read ([RetroArchCoreList]). */
    suspend fun retroArchCores(app: RetroArchApp): Map<String, Long>? = null

    /** LumenDo: whether an emulator's own [folder] has any file in it; null when it can't be read ([EmulatorStart]). */
    suspend fun holdsFiles(folder: EmulatorOwnFolder): Boolean? = null

    /** LumenDo: the firmware files Eden has, to their sizes; null when they can't be read ([EdenFirmware]). */
    suspend fun edenFirmware(): Map<String, Long>? = null

    /** LumenDo: whether Android lets [app] use every folder of the storage; null when it can't be read. */
    suspend fun hasAllFiles(app: AllFilesApp): Boolean? = null

    /** Allows Lumen itself (only its own package) to change system settings and Do Not Disturb, so Quick settings needs no Allow. */
    suspend fun grantQuickSettings(): Boolean = false

    /**
     * Whether [packageName] still runs: its task and processes as the shell uid sees them (read-only, ADR-0019
     * amendment). A backend that can't look says [RunStateResult.Unavailable].
     */
    suspend fun readRunState(packageName: String): RunStateResult = RunStateResult.Unavailable(state.value)

    /** The id of [packageName]'s newest task (read-only); null when none, or no backend can read it. */
    suspend fun taskIdOf(packageName: String): Int? = null

    /** The container of the game GameNative has open (`STEAM_1145360`), read as root; null when no backend can read it. */
    suspend fun gameNativeContainer(): String? = null

    /**
     * Puts Lumen's own accessibility service back in Android's enabled list (a force-stop of Lumen takes it out, D-4). The
     * caller names nothing; a backend that can't write secure settings says [AccessibilityEnableResult.Unavailable].
     */
    suspend fun enableOwnAccessibilityService(): AccessibilityEnableResult = AccessibilityEnableResult.Unavailable(state.value)

    /** LumenDo: switches Lumen's own accessibility service off and on again as root ([OwnAccessibilityRebind]); true once on. */
    suspend fun rebindOwnAccessibilityService(): Boolean = false

    /** A game that may be frozen later is starting: a backend that needs time to connect may start now. */
    fun prepareAppFreeze() = Unit

    /** Asks for the permission freezing needs (Shizuku's prompt), when that is what [freezeApp] lacked. */
    fun requestAppFreezePermission() = requestPermission()

    companion object {
        const val SEAT_FOLDER = "seat"
        const val EMULATOR_FOLDER = "emulator-files"
    }
}
