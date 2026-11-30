package moe.chenxy.oppopods.hook

import moe.chenxy.oppopods.pods.CapabilityProfileFactory
import moe.chenxy.oppopods.pods.DeviceModelRegistry
import moe.chenxy.oppopods.pods.DeviceProfile
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MiLinkSpatialAudioStateTest {
    private val state = MiLinkSpatialAudioState()
    private val air5Address = "02:00:00:00:00:A5"
    private val x3Address = "02:00:00:00:00:A3"

    private fun profileOf(id: String): DeviceProfile {
        val entries = JSONObject(File("src/main/assets/device_models.json").readText())
            .getJSONArray("whiteList")
        val entry = (0 until entries.length()).map { entries.getJSONObject(it) }
            .first { it.getString("id") == id }
        return CapabilityProfileFactory.from(DeviceModelRegistry.parse(entry, ""))
    }

    @Test
    fun air5ProHidesSpatialAudioEvenWhenTheGlobalOptionIsEnabled() {
        val profile = profileOf("06C410")
        assertTrue(profile.spatialSoundVisible)
        state.updateProfile(air5Address, profile)

        assertFalse(state.isEnabled(air5Address, optionEnabled = true))
    }

    @Test
    fun supportedHeadsetsStillRespectTheGlobalOption() {
        state.updateProfile(x3Address, profileOf("067410"))

        assertTrue(state.isEnabled(x3Address, optionEnabled = true))
        assertFalse(state.isEnabled(x3Address, optionEnabled = false))
    }

    @Test
    fun unknownDeviceStaysHiddenUntilItsOwnProfileArrives() {
        assertFalse(state.isEnabled(x3Address, optionEnabled = true))
        assertFalse(state.isEnabled(null, optionEnabled = true))
        state.updateProfile(x3Address, profileOf("067410"))

        assertTrue(state.isEnabled(x3Address.lowercase(), optionEnabled = true))
        assertFalse(state.isEnabled(air5Address, optionEnabled = true))
    }

    @Test
    fun anotherHeadsetsReportCannotEnableAir5ProsMenu() {
        state.updateProfile(air5Address, profileOf("06C410"))
        state.updateProfile(x3Address, profileOf("067410"))

        assertFalse(state.isEnabled(air5Address, optionEnabled = true))
        assertTrue(state.isEnabled(x3Address, optionEnabled = true))
    }

    @Test
    fun correctedProfileAndHotReloadRemovePreviouslyAdvertisedSupport() {
        state.updateProfile(air5Address, profileOf("067410"))
        assertTrue(state.isEnabled(air5Address, optionEnabled = true))

        state.updateProfile(air5Address.lowercase(), profileOf("06C410"))
        assertFalse(state.isEnabled(air5Address, optionEnabled = true))

        state.updateProfile(x3Address, profileOf("067410"))
        state.clear()
        assertFalse(state.isEnabled(x3Address, optionEnabled = true))
    }
}
