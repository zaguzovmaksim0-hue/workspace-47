package dev.junta.firmamobile.backupguard

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

// Producer independent of the reader. All files, keys and signatures are ephemeral.
internal class BackupFixture(
    val key: SecretKey = KeyGenerator.getInstance("HmacSHA256").apply { init(256) }.generateKey(),
) {

    class Item(
        val id: String,
        val bytes: ByteArray = byteArrayOf(),
        val declared: Int = bytes.size,
    )

    val items = listOf(Item("a.pdf", "documento".toByteArray()), Item("b.csig", byteArrayOf(1, 2)))

    fun manifest(
        contents: List<Item> = items,
        schema: Int = 1,
        generation: Long = 32L,
        extra: ByteArray = byteArrayOf(),
    ): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(schema)
            out.writeLong(generation)
            out.writeShort(contents.size)
            for (item in contents) {
                val id = item.id.toByteArray()
                out.writeShort(id.size)
                out.write(id)
                out.writeInt(item.declared)
                out.write(MessageDigest.getInstance("SHA-256").digest(item.bytes))
            }
            out.write(extra)
        }
        val body = bytes.toByteArray()
        val auth = Mac.getInstance("HmacSHA256")
        auth.init(key)
        return body + auth.doFinal("FirmaMobile:backupguard\u0000".toByteArray() + body)
    }

    fun zip(
        signed: ByteArray = manifest(),
        files: List<Item> = items,
        method: Int = ZipEntry.STORED,
    ): ByteArray {
        val target = ByteArrayOutputStream()
        ZipOutputStream(target).use { zip ->
            for (file in listOf(Item("manifest.dat", signed)) + files) {
                val header = ZipEntry(file.id)
                header.time = LocalDate.of(2000, 1, 1)
                    .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                header.method = method
                header.crc = CRC32().apply { update(file.bytes) }.value
                header.size = file.bytes.size.toLong()
                zip.putNextEntry(header)
                zip.write(file.bytes)
                zip.closeEntry()
            }
        }
        return target.toByteArray()
    }
}
