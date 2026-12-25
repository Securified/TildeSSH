package io.github.tildessh.data.storage

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.HexFormat

/** A crash or power cut leaves either the old or the new contents. */
internal fun File.writeAtomically(bytes: ByteArray) {
    val dir = absoluteFile.parentFile!!
    val tmp = File(dir, "$name.tmp")
    FileOutputStream(tmp).use { out ->
        out.write(bytes)
        out.fd.sync()
    }
    Files.move(tmp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    syncDirectory(dir)
}

/** Named after its contents, so relaunching with the same damaged file doesn't pile up copies. */
internal fun File.keepDamagedCopy(bytes: ByteArray) {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val id = HexFormat.of().formatHex(digest, 0, COPY_ID_BYTES)
    val copy = File(absoluteFile.parentFile, "$name.corrupt-$id")
    if (!copy.exists()) copy.writeAtomically(bytes)
}

private const val COPY_ID_BYTES = 8

/** Makes the rename survive a power cut. Windows, where unit tests may run, can't open a directory. */
private fun syncDirectory(dir: File) {
    try {
        FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
    } catch (_: IOException) {
    }
}
