package com.noop.protocol

// The WHOOP 5/MG "broadcast heart rate" device flag: its read request and the value in the reply.
// Used by WhoopBleClient.turnOffBroadcastHr; the write frame itself is built by whoop-rs.
object BroadcastHr {
    private const val KEY = "whoop_live_hr_in_adv_ind_pkt"
    private const val NAME_BYTES = 32

    // 5/MG reply layout: packet type @8, command @10, then origin seq, result, record, CRC32.
    private const val TYPE_AT = 8
    private const val CMD_AT = 10
    private const val RECORD_AT = 13
    private const val CRC_BYTES = 4
    private const val COMMAND_RESPONSE = 36

    private val name = KEY.toByteArray(Charsets.US_ASCII).copyOf(NAME_BYTES)

    /** Body of the value read: a 0x01 prefix and the NUL-padded flag name. */
    fun readRequest(): ByteArray = byteArrayOf(0x01) + name

    /** The flag a reply carries: true on, false off, null when the frame does not hold it. */
    fun stored(frame: ByteArray): Boolean? {
        val end = frame.size - CRC_BYTES
        if (end < RECORD_AT + NAME_BYTES + 1) return null
        if (frame[TYPE_AT].toInt() != COMMAND_RESPONSE) return null
        if ((frame[CMD_AT].toInt() and 0xFF) != CommandNumber.GET_DEVICE_CONFIG_VALUE.rawValue) return null
        val at = (RECORD_AT..end - NAME_BYTES - 1).firstOrNull { from ->
            name.indices.all { frame[from + it] == name[it] }
        } ?: return null
        return when (frame[at + NAME_BYTES].toInt().toChar()) {
            '1' -> true
            '0' -> false
            else -> null
        }
    }
}
