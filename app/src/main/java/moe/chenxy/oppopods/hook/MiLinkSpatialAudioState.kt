package moe.chenxy.oppopods.hook

import moe.chenxy.oppopods.pods.DeviceProfile
import java.util.concurrent.ConcurrentHashMap

/** MiLink 只为已收到配置且支持空间音频的设备开放原生三档菜单。 */
internal class MiLinkSpatialAudioState {
    private val spatialAudioByAddress = ConcurrentHashMap<String, Boolean>()

    fun updateProfile(address: String, profile: DeviceProfile) {
        spatialAudioByAddress[address.uppercase()] = profile.spatialAudioVisible
    }

    fun isEnabled(address: String?, optionEnabled: Boolean): Boolean =
        optionEnabled && address != null && spatialAudioByAddress[address.uppercase()] == true

    fun clear() {
        spatialAudioByAddress.clear()
    }
}
