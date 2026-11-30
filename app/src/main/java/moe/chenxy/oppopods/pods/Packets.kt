package moe.chenxy.oppopods.pods

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * OPPO earphone RFCOMM protocol packet definitions.
 *
 * Packet format (Little Endian for multi-byte fields):
 * Header(AA) + TotalLen(1B) + Res(0000) + Cmd(2B) + Seq(1B) + PayLen(2B) + Payload
 */

object OppoPackets {

    private var seqCounter: Int = 0x01

    private fun nextSeq(): Int {
        val seq = seqCounter
        seqCounter = if (seqCounter >= 0xFE) 0x01 else seqCounter + 1
        return seq
    }

    /** Build a complete OPPO protocol packet with auto-incrementing seq. */
    fun buildPacket(cmd: Int, seq: Int = nextSeq(), payload: ByteArray = byteArrayOf()): ByteArray =
        buildFrame(cmd, seq, payload)

    /** Build with fixed seq (for seed profile packets that need deterministic output). */
    fun buildPacketFixedSeq(cmd: Int, seq: Int = 0xF0, payload: ByteArray = byteArrayOf()): ByteArray =
        buildFrame(cmd, seq, payload)

    /**
     * OPOv1 组帧：`AA <长度:LEB128 1~2 字节> 00 00 <cmd LE16> <seq> <payLen LE16> <payload>`。
     *
     * 长度字段是变长整数：≥128 时必须写两字节，否则耳机按自己的变长解析会把
     * 后续所有字节读错。之前固定单字节，导致耳扫保存 / 耳扫滤波这类大包
     * 在耳机侧根本无法解析。
     */
    private fun buildFrame(cmd: Int, seq: Int, payload: ByteArray): ByteArray {
        val payLen = payload.size
        val totalLen = 7 + payLen
        val lengthBytes = if (totalLen < 0x80) 1 else 2
        val packet = ByteArray(1 + lengthBytes + totalLen)
        var index = 0
        packet[index++] = 0xAA.toByte()
        if (lengthBytes == 1) {
            packet[index++] = totalLen.toByte()
        } else {
            packet[index++] = ((totalLen and 0x7F) or 0x80).toByte()
            packet[index++] = ((totalLen shr 7) and 0xFF).toByte()
        }
        packet[index++] = 0x00
        packet[index++] = 0x00
        packet[index++] = (cmd and 0xFF).toByte()
        packet[index++] = ((cmd shr 8) and 0xFF).toByte()
        packet[index++] = seq.toByte()
        packet[index++] = (payLen and 0xFF).toByte()
        packet[index++] = ((payLen shr 8) and 0xFF).toByte()
        payload.copyInto(packet, index)
        return packet
    }

    /** Handshake (query remote capability): 0x0100 */
    fun buildHandshake(): ByteArray = buildPacket(Cmd.HANDSHAKE)

    /** Query notification capability: 0x0200 */
    fun buildQueryBroadcastCodes(): ByteArray = buildPacket(Cmd.QUERY_BROADCAST_CODES)

    /** Query current headset spatial type: 0x012A. */
    fun buildQueryHeadsetSpatialType(): ByteArray = buildPacket(Cmd.QUERY_HEADSET_SPATIAL_TYPE)

    /** Set the headset spatial type: 0x0422. */
    fun buildSetSpatialAudioMode(mode: Int): ByteArray = buildPacket(
        Cmd.SET_SPATIAL_AUDIO,
        payload = byteArrayOf(mode.coerceIn(SpatialAudioMode.OFF, SpatialAudioMode.HEAD_TRACKING).toByte()),
    )

    /** Legacy two-state spatial effect switch: 0x0403 feature 0x1B. */
    fun buildSetSpatialSound(enabled: Boolean): ByteArray = buildPacket(
        Cmd.SET_GAME_MODE,
        payload = byteArrayOf(BatchParamId.SPATIAL_SOUND.toByte(), if (enabled) 1 else 0),
    )

    /** Query product id (getRemotePID): 0x0103 */
    fun buildQueryProductId(): ByteArray = buildPacket(Cmd.QUERY_PRODUCT_ID)

    /** Query protocol color: 0x010B. Used to pick the matching official artwork. */
    fun buildQueryColor(): ByteArray = buildPacket(Cmd.QUERY_COLOR)

    /** Query the currently selected EQ preset: 0x010F */
    fun buildQueryEqualizer(): ByteArray = buildPacket(Cmd.QUERY_EQ)

    /** Query all device-side EQ entries, including custom presets: 0x0122 */
    fun buildQueryAllEqualizers(): ByteArray =
        buildPacket(Cmd.QUERY_EQ_ALL, payload = byteArrayOf(0x01, 0x05))

    /** Select an EQ preset by its device protocol index: 0x0406 */
    fun buildSetEqualizer(id: Int): ByteArray =
        buildPacket(Cmd.SET_EQ_PRESET, payload = byteArrayOf(id.toByte()))

    /** Create or update a custom EQ entry: 0x0418. */
    fun buildSaveEqualizer(
        id: Int,
        name: String,
        frequencies: List<Int>,
        gains: List<Int>,
        minValue: Int = -6,
        maxValue: Int = 6,
    ): ByteArray = buildPacket(
        Cmd.SET_EQ_DETAIL,
        payload = buildEqDetailPayload(
            actionType = if (id > 0) 2 else 1,
            id = id,
            name = name,
            frequencies = frequencies,
            gains = gains,
            minValue = minValue,
            maxValue = maxValue,
        ),
    )

    /** Delete a custom EQ entry: 0x0418 actionType=3. */
    fun buildDeleteEqualizer(entry: EqDevicePreset): ByteArray = buildPacket(
        Cmd.SET_EQ_DETAIL,
        payload = buildEqDetailPayload(
            actionType = 3,
            id = entry.id,
            name = entry.name,
            frequencies = entry.frequencies,
            gains = entry.gains,
            minValue = entry.minValue,
            maxValue = entry.maxValue,
        ),
    )

    /** Minimal delete payload used when the device did not return full EQ details. */
    fun buildDeleteEqualizer(id: Int): ByteArray = buildPacket(
        Cmd.SET_EQ_DETAIL,
        payload = byteArrayOf(0x03, 0xFA.toByte(), 0x06, id.toByte(), 0x00),
    )

    /**
     * Official Melody EqInfo payload:
     * [action][min][max][eqId][nameLength][name UTF-8][count][freq LE uint16][gain signed byte]...
     */
    private fun buildEqDetailPayload(
        actionType: Int,
        id: Int,
        name: String,
        frequencies: List<Int>,
        gains: List<Int>,
        minValue: Int,
        maxValue: Int,
    ): ByteArray {
        val safeFrequencies = (frequencies.ifEmpty { EqDefaults.FREQUENCIES }).take(32)
        val count = safeFrequencies.size.coerceAtLeast(1)
        val nameBytes = name.toByteArray(Charsets.UTF_8).take(255).toByteArray()
        val safeMinValue = minValue.coerceAtMost(maxValue).coerceIn(-128, 127)
        val safeMaxValue = maxValue.coerceAtLeast(safeMinValue).coerceIn(-128, 127)
        val payload = ByteArray(6 + nameBytes.size + count * 3)
        payload[0] = actionType.coerceIn(1, 3).toByte()
        payload[1] = safeMinValue.toByte()
        payload[2] = safeMaxValue.toByte()
        payload[3] = id.coerceIn(0, 255).toByte()
        payload[4] = nameBytes.size.toByte()
        nameBytes.copyInto(payload, 5)
        payload[5 + nameBytes.size] = count.toByte()
        for (index in 0 until count) {
            val offset = 6 + nameBytes.size + index * 3
            val frequency = safeFrequencies[index].coerceIn(0, 0xFFFF)
            payload[offset] = frequency.toByte()
            payload[offset + 1] = (frequency shr 8).toByte()
            val gain = gains.getOrNull(index) ?: 0
            payload[offset + 2] = gain.coerceIn(safeMinValue, safeMaxValue).toByte()
        }
        return payload
    }

    /**
     * Subscribe to notification events: 0x0205
     *
     * 部分固件（Enco X3）的 `0x8200` 能力表里**不包含耳道扫描事件 14**，
     * 但仍接受对它的订阅并在此后主动上报；官方 App 的说明也提到 X4
     * 「0200 未声明 14，却仍会发 event14」。因此这里固定补上检测需要用到的
     * 事件（4=贴合度、8=测听状态、14=耳道扫描），避免漏订阅导致耳扫一直超时。
     */
    fun buildSubscribeBroadcast(codes: List<Int>): ByteArray {
        val required = listOf(
            Cmd.EVENT_CODE_FIT_RESULT,
            Cmd.EVENT_CODE_HEARING_STATUS,
            Cmd.EVENT_CODE_EAR_SCAN,
        )
        val merged = (codes + required).distinct()
        val payload = byteArrayOf(merged.size.toByte()) + merged.map { it.toByte() }.toByteArray()
        return buildPacket(Cmd.SUBSCRIBE_BROADCAST, payload = payload)
    }
}

/**
 * OPOv1 流式拆包器。
 *
 * 帧头结构（与官方 OPOv1 一致）：
 * `AA <长度:LEB128 变长 1~2 字节> <control|保留位> <保留> [<fsn>] <inner...>`
 *
 * 关键点：**长度是变长整数而不是单字节**。之前按单字节解析、并把帧长上限设成
 * 512，导致任何长度 ≥128 的包都被算错并丢弃——耳道扫描 blob 与滤波曲线恰恰
 * 都是 KB 级，于是耳扫永远收不到 event 14、取曲线也永远超时。
 *
 * 大消息还会被拆成多帧（control 1=首片 2=中间 3=末片，fsn 从 1 递增），
 * 这里按序重组后再交给上层。
 *
 * 输出仍采用旧的帧布局（`AA ... cmd LE16 seq payLen LE16 payload`），
 * 但总长字节改为占位 0、真实长度只由 `payLen` 表示，这样既有解析器无需改动，
 * 又能承载任意长度的 payload。
 */
class OppoPacketFramer {
    private var pending = ByteArray(0)
    private var message = ByteArray(0)
    private var fragmenting = false
    private var nextFsn = 0

    fun reset() {
        pending = ByteArray(0)
        message = ByteArray(0)
        fragmenting = false
        nextFsn = 0
    }

    fun append(buffer: ByteArray, length: Int): List<ByteArray> {
        if (length <= 0) return emptyList()

        pending += buffer.copyOfRange(0, length)
        val frames = mutableListOf<ByteArray>()

        while (true) {
            val start = pending.indexOf(OPPO_PACKET_HEADER)
            if (start < 0) {
                pending = ByteArray(0)
                break
            }
            if (start > 0) pending = pending.copyOfRange(start, pending.size)

            // LEB128：最高位是续读标志，协议最多 2 字节（≤16383）。
            var declared = 0
            var lengthBytes = 0
            var headerReady = true
            while (true) {
                if (1 + lengthBytes >= pending.size) {
                    headerReady = false
                    break
                }
                val value = pending[1 + lengthBytes].toInt() and 0xFF
                lengthBytes++
                if (lengthBytes > OPPO_PACKET_MAX_LENGTH_BYTES) {
                    headerReady = false
                    break
                }
                declared = declared or ((value and 0x7F) shl (7 * (lengthBytes - 1)))
                if (value and 0x80 == 0) break
            }
            if (!headerReady) {
                // 头部还不完整：丢掉这个假头继续找下一个 AA，避免死等。
                if (pending.size >= 3) {
                    pending = pending.copyOfRange(1, pending.size)
                    continue
                }
                break
            }

            val frameSize = 1 + lengthBytes + declared
            if (declared < OPPO_PACKET_MIN_LENGTH || frameSize > OPPO_PACKET_MAX_FRAME_LEN) {
                pending = pending.copyOfRange(1, pending.size)
                continue
            }
            if (pending.size < frameSize) break

            val frame = pending.copyOfRange(0, frameSize)
            pending = pending.copyOfRange(frameSize, pending.size)
            decodeFrame(frame, lengthBytes, frames)
        }

        return frames
    }

    private fun decodeFrame(frame: ByteArray, lengthBytes: Int, out: MutableList<ByteArray>) {
        var offset = 1 + lengthBytes
        if (offset + 2 > frame.size) {
            reset()
            return
        }
        // 只用低 2 位；第二个 L1 头字节协议保留，直接跳过。
        val control = frame[offset].toInt() and 0x03
        offset += 2

        if (control == 0) {
            if (fragmenting) {
                reset()
                return
            }
            emit(frame.copyOfRange(offset, frame.size), out)
            return
        }

        if (offset >= frame.size) {
            reset()
            return
        }
        val fsn = frame[offset].toInt() and 0xFF
        offset++
        if (offset > frame.size) {
            reset()
            return
        }

        when (control) {
            1 -> {
                if (fragmenting || fsn != 0) {
                    reset()
                    return
                }
                fragmenting = true
                nextFsn = 1
                message = ByteArray(0)
            }

            else -> {
                if (!fragmenting || fsn != nextFsn) {
                    reset()
                    return
                }
                nextFsn++
            }
        }

        message += frame.copyOfRange(offset, frame.size)
        if (message.size > OPPO_PACKET_MAX_MESSAGE_LEN) {
            reset()
            return
        }
        if (control == 3) {
            val complete = message
            message = ByteArray(0)
            fragmenting = false
            nextFsn = 0
            emit(complete, out)
        }
    }

    /**
     * inner 布局：`cmd LE16 | seq | payloadLen LE16 | payload`。
     * 这里重新包装成标准帧（含 LEB128 长度），使大包也能被既有的
     * `commandOf` / `payloadOf` 正确解析。
     */
    private fun emit(inner: ByteArray, out: MutableList<ByteArray>) {
        if (inner.size < 5) return
        val payloadLen = (inner[3].toInt() and 0xFF) or ((inner[4].toInt() and 0xFF) shl 8)
        if (inner.size < 5 + payloadLen) return
        val command = (inner[0].toInt() and 0xFF) or ((inner[1].toInt() and 0xFF) shl 8)
        val seq = inner[2].toInt() and 0xFF
        val payload = inner.copyOfRange(5, 5 + payloadLen)
        out += OppoPackets.buildPacketFixedSeq(command, seq, payload)
    }

    companion object {
        private val OPPO_PACKET_HEADER = 0xAA.toByte()
        private const val OPPO_PACKET_MIN_LENGTH = 3
        private const val OPPO_PACKET_MAX_LENGTH_BYTES = 2

        /** 与官方 PacketDecoder.MaximumFrameBytes 一致。 */
        private const val OPPO_PACKET_MAX_FRAME_LEN = 12_388
        private const val OPPO_PACKET_MAX_MESSAGE_LEN = 65_535 + 5
    }
}

/** ANC mode values for OPPO earphones (used in SET commands). */
object AncMode {
    const val OFF = 0x01
    const val NOISE_CANCELLATION = 0x02
    const val TRANSPARENCY = 0x04
    const val ADAPTIVE_HIGH = 0x00
    const val ADAPTIVE_LOW = 0x08
}

/** Noise control mode enum for UI. */
enum class NoiseControlMode {
    OFF, NOISE_CANCELLATION, ADAPTIVE, TRANSPARENCY
}

/** Battery component index in response payload. */
object BatteryComponent {
    const val LEFT = 1
    const val RIGHT = 2
    const val CASE = 3
}

/** Feature IDs used by the switch-feature command/query. */
object GameModeFeature {
    const val LOW_LATENCY = 0x06
    const val MAIN = 0x28
}

/** Batch status query parameter IDs (0x810D response). */
object BatchParamId {
    const val AUTO_PLAY_PAUSE = 0x04
    const val DUAL_DEVICE = 0x11
    const val SPATIAL_SOUND = 0x1B
}

/** Spatial audio mode values. */
object SpatialAudioMode {
    const val OFF = 0x00
    const val FIXED = 0x01
    const val HEAD_TRACKING = 0x02
}

/** Protocol command codes. */
object Cmd {
    /** Query product id (getRemotePID) */
    const val QUERY_PRODUCT_ID = 0x0103
    /** Product id response */
    const val PRODUCT_ID_RESPONSE = 0x8103
    /** Query protocol color */
    const val QUERY_COLOR = 0x010B
    /** Protocol color response */
    const val COLOR_RESPONSE = 0x810B
    /** Set EQ preset */
    const val SET_EQ_PRESET = 0x0406
    /** Query current EQ preset */
    const val QUERY_EQ = 0x010F
    /** Current EQ preset response */
    const val EQ_RESPONSE = 0x810F
    /** EQ preset change notification */
    const val EQ_NOTIFY = 0x0504
    /** Query all device-side EQ entries */
    const val QUERY_EQ_ALL = 0x0122
    /** Create/update/delete custom EQ details */
    const val SET_EQ_DETAIL = 0x0418
    /** Custom EQ detail command response */
    const val SET_EQ_DETAIL_RESPONSE = 0x8418
    /** Set ANC mode */
    const val SET_ANC = 0x0404
    /** Set game mode */
    const val SET_GAME_MODE = 0x0403
    /** Set spatial audio mode */
    const val SET_SPATIAL_AUDIO = 0x0422
    /** Query headset spatial mode */
    const val QUERY_HEADSET_SPATIAL_TYPE = 0x012A
    /** Headset spatial mode response */
    const val HEADSET_SPATIAL_TYPE_RESPONSE = 0x812A
    /** Query battery */
    const val QUERY_BATTERY = 0x0106
    /** Battery response from earphone */
    const val BATTERY_RESPONSE = 0x8106
    /** Query ANC mode */
    const val QUERY_ANC_MODE = 0x010C
    /** ANC mode response */
    const val ANC_MODE_RESPONSE = 0x810C
    /** ANC mode change notification */
    const val ANC_MODE_NOTIFY = 0x0204
    /** Batch parameter query */
    const val QUERY_STATUS = 0x010D
    /** Batch parameter query response */
    const val QUERY_STATUS_RESPONSE = 0x810D
    /** Switch-feature response */
    const val SET_GAME_MODE_RESPONSE = 0x8403
    /** Spatial audio mode response */
    const val SET_SPATIAL_AUDIO_RESPONSE = 0x8422
    /** Spatial audio mode notification */
    const val SPATIAL_AUDIO_NOTIFY = 0x0510
    /** Query remote capability (handshake) */
    const val HANDSHAKE = 0x0100
    /** Handshake response */
    const val HANDSHAKE_RESPONSE = 0x8100
    /** Query notification capability */
    const val QUERY_BROADCAST_CODES = 0x0200
    /** Notification capability response */
    const val BROADCAST_CODES_RESPONSE = 0x8200
    /** Subscribe to notification events */
    const val SUBSCRIBE_BROADCAST = 0x0205

    /** 0x0204 事件码：贴合度结果 */
    const val EVENT_CODE_FIT_RESULT = 4
    /** 0x0204 事件码：测听状态 */
    const val EVENT_CODE_HEARING_STATUS = 8
    /** 0x0204 事件码：耳道扫描数据 */
    const val EVENT_CODE_EAR_SCAN = 14
    /** Subscribe response */
    const val SUBSCRIBE_BROADCAST_RESPONSE = 0x8205
}

/**
 * Parser for OPPO earphone battery response packets.
 *
 * Response packet format: AA + TotalLen + 0000 + Cmd(0x8106 = 06 81) + Seq + PayLen + Payload
 * Payload consists of pairs: [Index(1B), RawValue(1B)]
 *   Index: 1=Left, 2=Right, 3=Case
 *   RawValue: battery = value & 0x7F, charging = (value & 0x80) != 0
 */
object BatteryParser {

    data class BatteryInfo(
        val level: Int,
        val isCharging: Boolean
    )

    data class BatteryResult(
        val left: BatteryInfo?,
        val right: BatteryInfo?,
        val case: BatteryInfo?
    )

    /**
     * Parse a raw packet buffer for battery response (query response, Cmd=0x8106).
     * Returns null if the packet is not a valid battery response.
     */
    fun parse(data: ByteArray): BatteryResult? {
        // Minimum packet: AA + TotalLen + 00 00 + Cmd(2) + Seq(1) + PayLen(2) = 9 bytes header
        if (data.size < 9) return null
        if (data[0] != 0xAA.toByte()) return null

        // Check command = 0x8106 (stored as 06 81 in little endian at offsets 4,5)
        val cmdLow = data[4].toInt() and 0xFF
        val cmdHigh = data[5].toInt() and 0xFF
        val cmd = cmdLow or (cmdHigh shl 8)
        if (cmd != Cmd.BATTERY_RESPONSE) return null

        // PayLen at offsets 7,8 (little endian)
        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        val payloadStart = 9

        if (data.size < payloadStart + payLen) return null

        var left: BatteryInfo? = null
        var right: BatteryInfo? = null
        var case: BatteryInfo? = null

        var i = payloadStart
        while (i + 1 < payloadStart + payLen) {
            val index = data[i].toInt() and 0xFF
            val rawValue = data[i + 1].toInt() and 0xFF
            val level = rawValue and 0x7F
            val charging = (rawValue and 0x80) != 0
            val info = BatteryInfo(level, charging)

            when (index) {
                BatteryComponent.LEFT -> left = info
                BatteryComponent.RIGHT -> right = info
                BatteryComponent.CASE -> case = info
            }
            i += 2
        }

        return BatteryResult(left, right, case)
    }

    /**
     * Parse an active/unsolicited battery report (Cmd=0x0204, payload type=0x01).
     *
     * Active report format:
     * Payload[0] = 0x01 (report type: battery)
     * Payload[1] = count (number of index-value pairs)
     * Payload[2..] = [Index(1B), StatusValue(1B)] * count
     *
     * Returns null if the packet is not a valid active battery report.
     */
    fun parseActiveReport(data: ByteArray): BatteryResult? {
        if (data.size < 9) return null
        if (data[0] != 0xAA.toByte()) return null

        val cmdLow = data[4].toInt() and 0xFF
        val cmdHigh = data[5].toInt() and 0xFF
        val cmd = cmdLow or (cmdHigh shl 8)
        if (cmd != Cmd.ANC_MODE_NOTIFY) return null // 0x0204 = active status report

        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        val payloadStart = 9
        if (data.size < payloadStart + payLen) return null
        if (payLen < 2) return null

        // Check report type = 0x01 (battery)
        val reportType = data[payloadStart].toInt() and 0xFF
        if (reportType != 0x01) return null

        val count = data[payloadStart + 1].toInt() and 0xFF
        if (payLen < 2 + count * 2) return null

        var left: BatteryInfo? = null
        var right: BatteryInfo? = null
        var case: BatteryInfo? = null

        for (j in 0 until count) {
            val idx = payloadStart + 2 + j * 2
            if (idx + 1 >= data.size) break
            val index = data[idx].toInt() and 0xFF
            val rawValue = data[idx + 1].toInt() and 0xFF
            val level = rawValue and 0x7F
            val charging = (rawValue and 0x80) != 0
            val info = BatteryInfo(level, charging)

            when (index) {
                BatteryComponent.LEFT -> left = info
                BatteryComponent.RIGHT -> right = info
                BatteryComponent.CASE -> case = info
            }
        }

        return BatteryResult(left, right, case)
    }
}

/**
 * Parser for OPPO earphone ANC mode response/notification packets.
 *
 * Cmd: 0x810C (mode query response) or 0x0204 (mode change notification)
 * Scan payload for consecutive bytes 01 01 [Val1] [Val2]
 * Val mapping: 0x10 0x00=NC, 0x00 0x01=Transparency, 0x08 0x00=Off, 0x00 0x08=Adaptive
 * For NC mode, Val1 can also be a noise level: 0x80=Smart, 0x40=Light, 0x20=Medium, 0x10=Deep
 */
object AncModeParser {

    /**
     * [bitmapIndex] 是本次命中的协议位号（-1 表示静态表回退）。
     * 通透的人声变体（强化人声 / 聆听）会归并为 [NoiseControlMode.TRANSPARENCY]，
     * UI 再用位号在 `transparencyVariants` 中定位具体档位。
     */
    data class AncResult(
        val mode: NoiseControlMode,
        val noiseLevel: Int? = null,
        val bitmapIndex: Int = -1,
    )

    /**
     * 按机型索引表解析。[indexToName] 来自白名单 `noiseReductionMode` 的 protocolIndex，
     * 回报值是位图（低字节在前），取最低置位的那一位查表。
     * 表为空时回退到静态字节表 [parse]。
     */
    fun parse(
        data: ByteArray,
        indexToName: Map<Int, String>,
        isLegacyAnc: Boolean = false,
    ): AncResult? {
        if (indexToName.isEmpty()) return parse(data, isLegacyAnc)
        val payload = ancPayloadWindow(data) ?: return null
        val (val1, val2) = payload

        val bitmap = val1 or (val2 shl 8)
        for (index in 0 until 16) {
            if ((bitmap and (1 shl index)) == 0) continue
            val name = indexToName[index] ?: continue
            val mode = when (name) {
                AncKeys.OFF -> NoiseControlMode.OFF
                AncKeys.TRANSPARENCY, AncKeys.VOCAL_ENHANCE, AncKeys.LISTEN ->
                    NoiseControlMode.TRANSPARENCY
                AncKeys.ADAPTIVE -> NoiseControlMode.ADAPTIVE
                else -> NoiseControlMode.NOISE_CANCELLATION
            }
            val level = when (name) {
                AncKeys.SMART -> NoiseLevel.SMART
                AncKeys.LIGHT -> NoiseLevel.LIGHT
                AncKeys.MEDIUM -> NoiseLevel.MEDIUM
                AncKeys.DEEP -> NoiseLevel.DEEP
                else -> null
            }
            return AncResult(mode, level, index)
        }
        return null
    }

    /**
     * 静态字节表解析（白名单未命中时的回退）。
     * [isLegacyAnc] 为真时交换降噪/通透语义 —— 老机型（NC 落在位图 idx0 且无子模式）
     * 的位排布与现代机型相反。
     */
    @JvmOverloads
    fun parse(data: ByteArray, isLegacyAnc: Boolean = false): AncResult? {
        val payload = ancPayloadWindow(data) ?: return null
        val (val1, val2) = payload

        val result = when {
            val1 == 0x10 && val2 == 0x00 -> AncResult(NoiseControlMode.NOISE_CANCELLATION)
            val1 == 0x00 && val2 == 0x01 -> AncResult(NoiseControlMode.TRANSPARENCY)
            val1 == 0x08 && val2 == 0x00 -> AncResult(NoiseControlMode.OFF)
            val1 == 0x00 && val2 == 0x08 -> AncResult(NoiseControlMode.ADAPTIVE)
            val2 == 0x00 && val1 in NoiseLevel.ALL ->
                AncResult(NoiseControlMode.NOISE_CANCELLATION, noiseLevel = val1)
            else -> null
        } ?: return null

        return if (isLegacyAnc) result.copy(mode = swapLegacy(result.mode)) else result
    }

    /** 老机型降噪 ↔ 通透互换（关闭/自适应不变）。 */
    private fun swapLegacy(mode: NoiseControlMode): NoiseControlMode = when (mode) {
        NoiseControlMode.NOISE_CANCELLATION -> NoiseControlMode.TRANSPARENCY
        NoiseControlMode.TRANSPARENCY -> NoiseControlMode.NOISE_CANCELLATION
        else -> mode
    }

    /**
     * 定位 payload 中的 `01 01 [Val1] [Val2]` 窗口，返回后两字节。
     *
     * Val2 可能不存在：ANC 位图只在位号 ≥ 8 时才占第二字节，低位模式（关闭/降噪/
     * 通透等）的 payload 只有 `01 01 [bitmap]` 三字节。缺失时按 0 处理。
     */
    private fun ancPayloadWindow(data: ByteArray): Pair<Int, Int>? {
        if (data.size < 9) return null
        if (data[0] != 0xAA.toByte()) return null

        val cmdLow = data[4].toInt() and 0xFF
        val cmdHigh = data[5].toInt() and 0xFF
        val cmd = cmdLow or (cmdHigh shl 8)

        if (cmd != Cmd.ANC_MODE_RESPONSE && cmd != Cmd.ANC_MODE_NOTIFY) return null

        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        val payloadStart = 9

        if (data.size < payloadStart + payLen) return null

        // For 0x0204, only process ANC-related eventCodes (0x03=mode change, 0x04=fit detection)
        if (cmd == Cmd.ANC_MODE_NOTIFY && payLen > 0) {
            val reportType = data[payloadStart].toInt() and 0xFF
            if (reportType != 0x03 && reportType != 0x04) return null
        }

        val payloadEnd = minOf(payloadStart + payLen, data.size)
        for (i in payloadStart until payloadEnd - 2) {
            if (data[i] != 0x01.toByte() || data[i + 1] != 0x01.toByte()) continue
            val val1 = data[i + 2].toInt() and 0xFF
            val val2 = if (i + 3 < payloadEnd) data[i + 3].toInt() and 0xFF else 0
            return val1 to val2
        }
        return null
    }

    /** Legacy wrapper returning only the mode (backward compat for callers that don't need noise level). */
    fun parseMode(data: ByteArray): NoiseControlMode? = parse(data)?.mode
}

/**
 * 解析 0x8103 productId 响应，返回 6 位大写 hex（与白名单 `id` 字段对应）。
 * payload 格式：[status(1)][productId(3B 小端)]，status 非 0 或长度不符视为无效。
 */
object ProductIdParser {
    fun parse(data: ByteArray): String? {
        if (data.size < 9) return null
        if (data[0] != 0xAA.toByte()) return null

        val cmd = (data[4].toInt() and 0xFF) or ((data[5].toInt() and 0xFF) shl 8)
        if (cmd != Cmd.PRODUCT_ID_RESPONSE) return null

        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        val payloadStart = 9
        if (payLen != 4 || data.size < payloadStart + payLen) return null
        if ((data[payloadStart].toInt() and 0xFF) != 0x00) return null

        val id = (data[payloadStart + 1].toInt() and 0xFF) or
                ((data[payloadStart + 2].toInt() and 0xFF) shl 8) or
                ((data[payloadStart + 3].toInt() and 0xFF) shl 16)
        return "%06X".format(id)
    }
}

object ColorParser {
    /**
     * 解析 0x810B：payload `[status(1)][color(1)]`。
     * 颜色是型号配色编号，用于请求对应的欢律官方素材；未知时返回 null。
     */
    fun parse(data: ByteArray): Int? {
        if (data.size < 11) return null
        if (data[0] != 0xAA.toByte()) return null
        val cmd = (data[4].toInt() and 0xFF) or ((data[5].toInt() and 0xFF) shl 8)
        if (cmd != Cmd.COLOR_RESPONSE) return null
        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        if (payLen < 2 || data.size < 9 + payLen) return null
        if ((data[9].toInt() and 0xFF) != 0) return null
        return data[10].toInt() and 0xFF
    }
}

/**
 * EQ status and device-side preset parsers.
 *
 * 0x810F/0x0504 payload: [status][eqId].
 * 0x8122 payload: [status][count] followed by entries formatted as
 * [selected][min][max][eqId][nameLength][name UTF-8][frequencyCount]
 * and frequency/gain triples ([frequency LE uint16][gain signed byte]).
 */
object EqParser {

    data class DevicePreset(
        val id: Int,
        val name: String,
        val selected: Boolean,
        val minValue: Int = -6,
        val maxValue: Int = 6,
        val frequencies: List<Int> = emptyList(),
        val gains: List<Int> = emptyList(),
    )

    fun parseCurrent(data: ByteArray): Int? {
        if (data.size < 11 || data[0] != 0xAA.toByte()) return null
        val cmd = (data[4].toInt() and 0xFF) or ((data[5].toInt() and 0xFF) shl 8)
        if (cmd != Cmd.EQ_RESPONSE && cmd != Cmd.EQ_NOTIFY) return null

        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        if (payLen < 2 || data.size < 9 + payLen) return null
        if ((data[9].toInt() and 0xFF) != 0) return null
        return data[10].toInt() and 0xFF
    }

    fun parseAll(data: ByteArray): List<DevicePreset> {
        if (data.size < 11 || data[0] != 0xAA.toByte()) return emptyList()
        val cmd = (data[4].toInt() and 0xFF) or ((data[5].toInt() and 0xFF) shl 8)
        if (cmd != (Cmd.QUERY_EQ_ALL or 0x8000)) return emptyList()

        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        val payloadStart = 9
        val payloadEnd = payloadStart + payLen
        if (payLen < 2 || data.size < payloadEnd) return emptyList()
        if ((data[payloadStart].toInt() and 0xFF) != 0) return emptyList()

        val count = data[payloadStart + 1].toInt() and 0xFF
        var position = payloadStart + 2
        val result = mutableListOf<DevicePreset>()
        var parsedCount = 0
        while (parsedCount < count && position + 5 <= payloadEnd) {

            val selected = data[position].toInt() and 0xFF != 0
            val minValue = data[position + 1].toInt()
            val maxValue = data[position + 2].toInt()
            val eqId = data[position + 3].toInt() and 0xFF
            val nameLength = data[position + 4].toInt() and 0xFF
            position += 5
            if (position + nameLength > payloadEnd) break

            val name = data.copyOfRange(position, position + nameLength)
                .toString(Charsets.UTF_8)
                .trim()
            position += nameLength
            if (position >= payloadEnd) break

            val frequencyCount = data[position].toInt() and 0xFF
            position += 1
            val frequencyBytes = frequencyCount * 3
            if (position + frequencyBytes > payloadEnd) break

            val frequencies = ArrayList<Int>(frequencyCount)
            val gains = ArrayList<Int>(frequencyCount)
            repeat(frequencyCount) { index ->
                val offset = position + index * 3
                frequencies += (data[offset].toInt() and 0xFF) or
                        ((data[offset + 1].toInt() and 0xFF) shl 8)
                gains += data[offset + 2].toInt()
            }
            position += frequencyBytes

            result += DevicePreset(
                id = eqId,
                name = name,
                selected = selected,
                minValue = minValue,
                maxValue = maxValue,
                frequencies = frequencies,
                gains = gains,
            )
            parsedCount++
        }
        return result
    }

    /** Distinguishes a valid `0x8122` response with zero entries from an unrelated packet. */
    fun isAllResponse(data: ByteArray): Boolean {
        if (data.size < 11 || data[0] != 0xAA.toByte()) return false
        val cmd = (data[4].toInt() and 0xFF) or ((data[5].toInt() and 0xFF) shl 8)
        if (cmd != (Cmd.QUERY_EQ_ALL or 0x8000)) return false
        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        return payLen >= 2 && data.size >= 9 + payLen &&
                (data[9].toInt() and 0xFF) == 0
    }
}

/**
 * Parser for game mode status from batch parameter query response (Cmd=0x810D).
 */
object GameModeParser {

    data class Status(
        val mainEnabled: Boolean?,
        val lowLatencyEnabled: Boolean?,
        val autoPlayPause: Boolean? = null,
        val dualDevice: Boolean? = null,
        val spatialSound: Boolean? = null
    )

    fun parseForFeature(data: ByteArray, featureId: Int): Boolean? {
        val status = parseStatus(data) ?: return null
        return when (featureId) {
            GameModeFeature.LOW_LATENCY -> status.lowLatencyEnabled
            else -> status.mainEnabled
        }
    }

    fun parseStatus(data: ByteArray): Status? {
        if (data.size < 9) return null
        if (data[0] != 0xAA.toByte()) return null

        val cmdLow = data[4].toInt() and 0xFF
        val cmdHigh = data[5].toInt() and 0xFF
        val cmd = cmdLow or (cmdHigh shl 8)
        if (cmd != Cmd.QUERY_STATUS_RESPONSE) return null

        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        val payloadStart = 9

        if (data.size < payloadStart + payLen) return null

        val structuredStatus = parseStructuredFeaturePairs(data, payloadStart, payLen)
        if (structuredStatus != null) return structuredStatus

        var mainEnabled: Boolean? = null
        var lowLatencyEnabled: Boolean? = null
        var autoPlayPause: Boolean? = null
        var dualDevice: Boolean? = null
        var spatialSound: Boolean? = null
        for (i in payloadStart until minOf(payloadStart + payLen - 1, data.size - 1)) {
            val value = data[i + 1].toInt() and 0xFF
            if (value != 0x00 && value != 0x01) continue
            when (data[i].toInt() and 0xFF) {
                GameModeFeature.MAIN -> mainEnabled = value == 0x01
                GameModeFeature.LOW_LATENCY -> lowLatencyEnabled = value == 0x01
                BatchParamId.AUTO_PLAY_PAUSE -> autoPlayPause = value == 0x01
                BatchParamId.DUAL_DEVICE -> dualDevice = value == 0x01
                BatchParamId.SPATIAL_SOUND -> spatialSound = value == 0x01
            }
        }
        return if (mainEnabled != null || lowLatencyEnabled != null || autoPlayPause != null || dualDevice != null || spatialSound != null) {
            Status(mainEnabled, lowLatencyEnabled, autoPlayPause, dualDevice, spatialSound)
        } else {
            null
        }
    }

    private fun parseStructuredFeaturePairs(data: ByteArray, payloadStart: Int, payLen: Int): Status? {
        if (payLen < 2) return null

        val statusByte = data[payloadStart].toInt() and 0xFF
        val count = data[payloadStart + 1].toInt() and 0xFF
        if (statusByte != 0x00 || count <= 0 || payLen < 2 + count * 2) return null

        var mainEnabled: Boolean? = null
        var lowLatencyEnabled: Boolean? = null
        var autoPlayPause: Boolean? = null
        var dualDevice: Boolean? = null
        var spatialSound: Boolean? = null
        for (j in 0 until count) {
            val index = payloadStart + 2 + j * 2
            val featureId = data[index].toInt() and 0xFF
            val enabled = (data[index + 1].toInt() and 0xFF) == 0x01
            when (featureId) {
                GameModeFeature.MAIN -> mainEnabled = enabled
                GameModeFeature.LOW_LATENCY -> lowLatencyEnabled = enabled
                BatchParamId.AUTO_PLAY_PAUSE -> autoPlayPause = enabled
                BatchParamId.DUAL_DEVICE -> dualDevice = enabled
                BatchParamId.SPATIAL_SOUND -> spatialSound = enabled
            }
        }
        return if (mainEnabled != null || lowLatencyEnabled != null || autoPlayPause != null || dualDevice != null || spatialSound != null) {
            Status(mainEnabled, lowLatencyEnabled, autoPlayPause, dualDevice, spatialSound)
        } else {
            null
        }
    }
}

object SpatialAudioParser {
    fun parseModeResponse(packet: ByteArray): Int? = parseModePacket(packet, Cmd.HEADSET_SPATIAL_TYPE_RESPONSE)

    fun parseModeNotify(packet: ByteArray): Int? {
        return parseModePacket(packet, Cmd.SPATIAL_AUDIO_NOTIFY)
    }

    private fun parseModePacket(packet: ByteArray, expectedCommand: Int): Int? {
        if (packet.size < 10 || packet[0] != 0xAA.toByte()) return null
        val cmd = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (cmd != expectedCommand) return null
        val payLen = (packet[7].toInt() and 0xFF) or ((packet[8].toInt() and 0xFF) shl 8)
        val payloadStart = 9
        if (packet.size < payloadStart + payLen) return null

        val modeIndex = if (expectedCommand == Cmd.HEADSET_SPATIAL_TYPE_RESPONSE) {
            if (payLen < 2 || packet[payloadStart].toInt() != 0) return null
            payloadStart + 1
        } else {
            if (payLen < 1) return null
            payloadStart
        }
        val mode = packet[modeIndex].toInt() and 0xFF
        return mode.takeIf { it in SpatialAudioMode.OFF..SpatialAudioMode.HEAD_TRACKING }
    }

    fun parseSetResponseStatus(packet: ByteArray): Int? {
        if (packet.size < 10 || packet[0] != 0xAA.toByte()) return null
        val cmd = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (cmd != Cmd.SET_SPATIAL_AUDIO_RESPONSE) return null
        val payLen = (packet[7].toInt() and 0xFF) or ((packet[8].toInt() and 0xFF) shl 8)
        if (payLen < 1 || packet.size < 9 + payLen) return null
        return packet[9].toInt() and 0xFF
    }
}

/** Parses the remote command bitmap returned by the 0x0100 handshake. */
object RemoteCapabilityParser {
    // Official HeyMelody 17.6.5 maps handshake bit 47 to both 0x0422 and 0x012A.
    private const val HEADSET_SPATIAL_TYPE_CAPABILITY_BIT = 47

    /** Returns null for non-handshake packets and a support value for 0x8100 responses. */
    fun supportsHeadsetSpatialType(packet: ByteArray): Boolean? {
        if (packet.size < 10 || packet[0] != 0xAA.toByte()) return null
        val cmd = (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)
        if (cmd != Cmd.HANDSHAKE_RESPONSE) return null

        val payLen = (packet[7].toInt() and 0xFF) or ((packet[8].toInt() and 0xFF) shl 8)
        val payloadStart = 9
        if (payLen < 1 || packet.size < payloadStart + payLen) return false
        if (packet[payloadStart].toInt() != 0) return false

        val capabilityByteIndex = payloadStart + 1 + HEADSET_SPATIAL_TYPE_CAPABILITY_BIT / 8
        if (capabilityByteIndex >= payloadStart + payLen) return false
        val bitMask = 1 shl (HEADSET_SPATIAL_TYPE_CAPABILITY_BIT % 8)
        return (packet[capabilityByteIndex].toInt() and 0xFF and bitMask) != 0
    }
}

object SwitchFeatureSetParser {
    data class Result(
        val status: Int,
        val value: Int?
    )

    fun parse(data: ByteArray): Result? {
        if (data.size < 9) return null
        if (data[0] != 0xAA.toByte()) return null

        val cmdLow = data[4].toInt() and 0xFF
        val cmdHigh = data[5].toInt() and 0xFF
        val cmd = cmdLow or (cmdHigh shl 8)
        if (cmd != Cmd.SET_GAME_MODE_RESPONSE) return null

        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        val payloadStart = 9
        if (payLen <= 0 || data.size < payloadStart + payLen) return null

        val status = data[payloadStart].toInt() and 0xFF
        val value = if (payLen > 1) data[payloadStart + 1].toInt() and 0xFF else null
        return Result(status, value)
    }
}

/** 已连接设备信息（来自耳机 0x0204 eventCode=0x06 主动上报）。 */
@Parcelize
data class ConnectedDevice(
    val mac: String,
    val connected: Boolean,
    val active: Boolean,
    val name: String
) : Parcelable

/** 解析 0x0204 主动上报中的已连接设备信息（eventCode=0x06, MultiConnectInformations）。 */
object ConnectedDevicesParser {
    private const val EVENT_CODE = 0x06

    /**
     * 从原始外层包解析已连接设备列表。
     * payload 格式: [0x06] [Count] [Device1] [Device2] ...
     * 每台设备: [MAC 6B LE] [ProfileFlags 1B] [ConnState 1B] [IsActive 1B] [NameLen 1B] [Name UTF-8]
     */
    fun parse(data: ByteArray): List<ConnectedDevice>? {
        if (data.size < 9) return null
        if (data[0] != 0xAA.toByte()) return null

        val cmdLow = data[4].toInt() and 0xFF
        val cmdHigh = data[5].toInt() and 0xFF
        val cmd = cmdLow or (cmdHigh shl 8)
        if (cmd != Cmd.ANC_MODE_NOTIFY) return null // 0x0204

        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        val payloadStart = 9
        if (data.size < payloadStart + payLen) return null
        if (payLen < 2) return null

        val eventCode = data[payloadStart].toInt() and 0xFF
        if (eventCode != EVENT_CODE) return null

        val count = data[payloadStart + 1].toInt() and 0xFF
        val devices = mutableListOf<ConnectedDevice>()
        var i = payloadStart + 2

        for (d in 0 until count) {
            if (i + 11 > data.size) break
            val macBytes = data.sliceArray(i until i + 6)
            val mac = macBytes.reversed().joinToString(":") { "%02X".format(it) }
            i += 6
            i += 1 // profileFlags
            val connectionState = data[i].toInt() and 0xFF
            i += 1
            val isActive = data[i].toInt() and 0xFF == 0x01
            i += 1
            val nameLen = data[i].toInt() and 0xFF
            i += 1
            val name = if (nameLen > 0 && i + nameLen <= data.size) {
                data.sliceArray(i until i + nameLen).decodeToString()
            } else ""
            i += nameLen

            devices.add(ConnectedDevice(
                mac = mac,
                connected = connectionState == 0x02,
                active = isActive,
                name = name
            ))
        }
        return devices
    }
}

/** 解析 0x8200 通知能力响应，返回耳机支持的 eventCode 列表。 */
object BroadcastCodesParser {
    fun parse(data: ByteArray): List<Int>? {
        if (data.size < 9) return null
        if (data[0] != 0xAA.toByte()) return null

        val cmdLow = data[4].toInt() and 0xFF
        val cmdHigh = data[5].toInt() and 0xFF
        val cmd = cmdLow or (cmdHigh shl 8)
        if (cmd != Cmd.BROADCAST_CODES_RESPONSE) return null

        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        val payloadStart = 9
        if (data.size < payloadStart + payLen || payLen < 2) return null

        val status = data[payloadStart].toInt() and 0xFF
        if (status != 0x00) return null

        val count = data[payloadStart + 1].toInt() and 0xFF
        if (payLen < 2 + count) return null

        return (0 until count).mapNotNull { i ->
            val idx = payloadStart + 2 + i
            if (idx < data.size) data[idx].toInt() and 0xFF else null
        }
    }
}

/**
 * 解析智能降噪模式下耳机主动推送的当前自动应用降噪等级通知。
 *
 * cmd 0x0204, type 0x03, key 0x04。
 * bitmap 中 bit 4 = 深度, bit 5 = 中度, bit 6 = 轻度。
 * 返回 [NoiseLevel] 常量，或 null（非智能等级通知）。
 */
object SmartAncLevelParser {
    fun parse(data: ByteArray): Int? {
        if (data.size < 9) return null
        if (data[0] != 0xAA.toByte()) return null
        val cmd = (data[4].toInt() and 0xFF) or ((data[5].toInt() and 0xFF) shl 8)
        if (cmd != Cmd.ANC_MODE_NOTIFY) return null
        val payLen = (data[7].toInt() and 0xFF) or ((data[8].toInt() and 0xFF) shl 8)
        val payloadStart = 9
        if (data.size < payloadStart + payLen || payLen < 4) return null
        if ((data[payloadStart].toInt() and 0xFF) != 0x03) return null
        if ((data[payloadStart + 1].toInt() and 0xFF) != 0x04) return null
        if ((data[payloadStart + 2].toInt() and 0xFF) != 0x01) return null

        val bitmapStart = payloadStart + 3
        val bitmapEnd = payloadStart + payLen
        for (i in bitmapStart until bitmapEnd) {
            val b = data[i].toInt() and 0xFF
            if (b == 0) continue
            for (n in 0..7) {
                if ((b and (1 shl n)) == 0) continue
                val bit = (i - bitmapStart) * 8 + n
                return when (bit) {
                    4 -> NoiseLevel.DEEP
                    5 -> NoiseLevel.MEDIUM
                    6 -> NoiseLevel.LIGHT
                    else -> null
                }
            }
        }
        return null
    }
}
