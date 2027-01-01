package dev.odinportal.lumen.core.emulators

import dev.odinportal.lumen.core.retro.ConfigText

/**
 * LumenDo (user, 2027-01-01): Artemis set for streaming on this console: a screen of its own on the PC (Apollo and its forks,
 * Vibepollo among them), its lowest latency and balanced frame pacing. Names and values as in its preferences.xml, checked
 * on 2027-01-01.
 *
 * Artemis writes all its defaults down the first time it opens, so what the player chose can't be told from them by their
 * presence: only an option still at its default is changed, and only once per install, so one put back stays.
 */
class ArtemisSettings(
    private val editor: EmulatorFileEditor,
    /** When Artemis was installed; null when it isn't there. */
    private val installedAt: () -> Long?,
    /** The install that was already set. */
    private val doneFor: () -> Long?,
    private val setDone: (Long) -> Unit,
    /** `Build.SOC_MODEL`. */
    private val chip: String,
) {
    fun isWaiting(): Boolean = installedAt()?.let { it != doneFor() } == true

    suspend fun set(): EmulatorEdit {
        val install = installedAt() ?: return EmulatorEdit.NOT_SET_UP
        val result = editor.edit(PACKAGE, listOf(FILE)) { texts -> texts[FILE]?.let { mapOf(FILE to changed(it)) }.orEmpty() }
        if (result == EmulatorEdit.DONE) setDone(install)
        return result
    }

    private fun changed(xml: String): String {
        var text = xml
        if ((ConfigText.preference(text, PACING) ?: "latency") == "latency") text = ConfigText.putPreference(text, PACING, "balanced")
        for (switch in listOfNotNull(VIRTUAL_DISPLAY, LOW_LATENCY.takeIf { chip.uppercase() in LOW_LATENCY_CHIPS })) {
            if (ConfigText.preference(text, switch) != "true") text = ConfigText.putOn(text, switch)
        }
        return text
    }

    companion object {
        const val PACKAGE = "com.limelight.noir"
        private const val FILE = "/data/user/0/$PACKAGE/shared_prefs/${PACKAGE}_preferences.xml"
        private const val PACING = "frame_pacing"
        private const val VIRTUAL_DISPLAY = "checkbox_use_virtual_display"
        private const val LOW_LATENCY = "checkbox_ultra_low_latency"

        /** Snapdragon 8 Gen 2 (Odin 2), 8 Gen 3, 8s Gen 3 and 8 Elite (Odin 3 says CQ8725S): the ones Artemis names. */
        private val LOW_LATENCY_CHIPS = setOf("SM8550", "QCS8550", "SM8650", "SM8635", "SM8750", "CQ8725S")
    }
}
