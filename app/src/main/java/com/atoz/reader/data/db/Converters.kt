package com.atoz.reader.data.db

import androidx.room.TypeConverter
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Converters {
    // 分页偏移与事务命中偏移统一用小端 Long 序列化，跨设备读写保持一致。
    @TypeConverter
    fun longArrayToBytes(values: LongArray?): ByteArray? {
        if (values == null) return null
        val buffer = ByteBuffer.allocate(values.size * Long.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { buffer.putLong(it) }
        return buffer.array()
    }

    @TypeConverter
    fun bytesToLongArray(bytes: ByteArray?): LongArray? {
        if (bytes == null) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = bytes.size / Long.SIZE_BYTES
        return LongArray(count) { buffer.long }
    }
}
