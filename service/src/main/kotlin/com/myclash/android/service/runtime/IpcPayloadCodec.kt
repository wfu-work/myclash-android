package com.myclash.android.service.runtime

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

object IpcPayloadCodec {
    const val MAX_YAML_BYTES = 8 * 1024 * 1024
    const val MAX_SNAPSHOT_BYTES = 16 * 1024 * 1024
    const val PIPE_THRESHOLD = 65_536

    fun readYaml(input: InputStream, expectedSize: Int): ByteArray {
        require(expectedSize in 1..MAX_YAML_BYTES) { "配置文件为空或超过 8 MiB 上限" }
        return readExact(input, expectedSize, MAX_YAML_BYTES)
    }

    fun readExact(input: InputStream, expectedSize: Int, limit: Int): ByteArray {
        require(expectedSize in 1..limit)
        val data = ByteArray(expectedSize)
        var offset = 0
        while (offset < expectedSize) {
            val read = input.read(data, offset, expectedSize - offset)
            require(read > 0) { "数据传输不完整" }
            offset += read
        }
        require(input.read() == -1) { "数据超出声明长度" }
        return data
    }

    fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        require(maxBytes > 0) { "maxBytes must be positive" }
        val out = ByteArrayOutputStream(minOf(maxBytes, 32_768))
        val chunk = ByteArray(16_384)
        var total = 0
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            if (n == 0) continue
            total += n
            if (total > maxBytes) {
                throw IllegalArgumentException("配置文件超过上限 (${maxBytes / (1024 * 1024)} MiB)")
            }
            out.write(chunk, 0, n)
        }
        if (total == 0) {
            throw IllegalArgumentException("配置文件为空")
        }
        return out.toByteArray()
    }

    fun gzipEncode(utf8Text: String): ByteArray {
        val raw = utf8Text.encodeToByteArray()
        val bos = ByteArrayOutputStream(minOf(raw.size, 8192))
        GZIPOutputStream(bos).use { gz -> gz.write(raw) }
        return bos.toByteArray()
    }

    fun gzipDecode(compressed: ByteArray): String {
        if (compressed.isEmpty()) return ""
        return GZIPInputStream(ByteArrayInputStream(compressed)).use { gz ->
            gz.readBytes().decodeToString()
        }
    }
}
