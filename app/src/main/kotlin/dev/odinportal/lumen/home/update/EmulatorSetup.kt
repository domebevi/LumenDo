package dev.odinportal.lumen.home.update

import dev.odinportal.lumen.core.emulators.BiosGift
import dev.odinportal.lumen.core.emulators.EmulatorEdit
import dev.odinportal.lumen.core.emulators.EmulatorPlan
import dev.odinportal.lumen.core.emulators.SystemsFolder

/** LumenDo (user, 2027-01-01): what comes next until the recommended emulators are installed and use the player's folders. */
sealed interface SetupNext {
    data class Install(val apps: List<CatalogApp>) : SetupNext

    /** Everything is installed, and nothing more can be done here: there is no root. */
    data object NoRoot : SetupNext
    data object ChooseSystems : SetupNext

    /** Folders to make and set, which LumenDo does by itself. */
    data class SetFolders(val apps: List<CatalogApp>) : SetupNext

    /** [app] makes its settings the first time it starts. */
    data class Open(val app: CatalogApp) : SetupNext
    data class Allow(val app: CatalogApp) : SetupNext
    /** Keys and firmware in BIOS that Eden doesn't have yet. */
    data class GiveBios(val gifts: List<BiosGift>) : SetupNext
    data class Cores(val cores: List<String>) : SetupNext

    /** Only [app] itself can be given its [folder] in SYSTEMS. */
    data class ChooseIn(val app: CatalogApp, val folder: String) : SetupNext

    /** [app]'s files are still elsewhere: the player has to move them to [folder] in SYSTEMS. */
    data class MoveFiles(val app: CatalogApp, val folder: String) : SetupNext
    data object Ready : SetupNext
}

/** The app [this] waits for the player in, who can go on without it; null for a step that is LumenDo's own, or for all. */
fun SetupNext.waitsIn(): CatalogApp? = when (this) {
    is SetupNext.Open -> app
    is SetupNext.Allow -> app
    is SetupNext.ChooseIn -> app
    is SetupNext.MoveFiles -> app
    else -> null
}

object EmulatorSetup {
    const val EDEN = "dev.eden.eden_emulator"

    /** The apps installed in one go, without those [installed] or passed over. */
    fun missing(installed: (String) -> Boolean, passed: (String) -> Boolean): List<CatalogApp> =
        EmulatorCatalog.apps.filter { it.inSetup && !installed(it.packageName) && !passed(it.packageName) }

    /**
     * First what can be done for every emulator at once, then what each needs of the player. [plans]: the installed ones
     * with a folder in SYSTEMS; [cores]: RetroArch's still missing, null when it isn't known; [gifts]: what BIOS has for
     * Eden, which can take it only once it was opened ([openEden]: it wasn't).
     */
    fun next(
        missing: List<CatalogApp>,
        root: Boolean,
        systems: Boolean,
        plans: Map<CatalogApp, EmulatorPlan>,
        cores: List<String>?,
        gifts: List<BiosGift> = emptyList(),
        openEden: Boolean = false,
    ): SetupNext {
        fun first(match: (EmulatorPlan) -> Boolean) = plans.entries.firstOrNull { match(it.value) }
        if (missing.isNotEmpty()) return SetupNext.Install(missing)
        if (!root) return SetupNext.NoRoot
        if (!systems) return SetupNext.ChooseSystems
        plans.filterValues { it is EmulatorPlan.MakeFolder || it is EmulatorPlan.Set }.keys.toList().ifEmpty { null }?.let { return SetupNext.SetFolders(it) }
        first { it == EmulatorPlan.Unknown }?.let { return SetupNext.Open(it.key) }
        if (openEden) EmulatorCatalog.of(EDEN)?.let { return SetupNext.Open(it) }
        first { it == EmulatorPlan.AllowFiles }?.let { return SetupNext.Allow(it.key) }
        if (gifts.isNotEmpty()) return SetupNext.GiveBios(gifts)
        if (!cores.isNullOrEmpty()) return SetupNext.Cores(cores)
        first { it is EmulatorPlan.ChooseInApp }?.let { return SetupNext.ChooseIn(it.key, (it.value as EmulatorPlan.ChooseInApp).name) }
        first { it is EmulatorPlan.MoveSaves }?.let { return SetupNext.MoveFiles(it.key, (it.value as EmulatorPlan.MoveSaves).name) }
        return SetupNext.Ready
    }

    /** Makes and sets [apps]' folders; the ones that couldn't be, and why. */
    suspend fun setFolders(folders: SystemsFolder, apps: List<CatalogApp>): Map<CatalogApp, EmulatorEdit> = buildMap {
        for (app in apps) {
            val result = when {
                !folders.makeFolders(app.packageName) -> EmulatorEdit.FAILED
                folders.plan(app.packageName) is EmulatorPlan.Set -> folders.apply(app.packageName)
                else -> EmulatorEdit.DONE
            }
            if (result != EmulatorEdit.DONE) put(app, result)
        }
    }
}
