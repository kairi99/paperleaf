// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.storage

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * Every file-system step the store uses. The store never touches files any other way, so tests can swap in a version
 * that fails at one chosen step.
 */
interface FileOps {
    /** Child files and folders of [dir]; empty if it doesn't exist. */
    fun listDirectory(dir: File): List<File>
    fun readBytes(file: File): ByteArray

    /** Size of a plain file, or -1 if [file] is missing, is a folder or is a symbolic link. */
    fun regularFileSize(file: File): Long
    fun isRealDirectory(dir: File): Boolean
    fun createDirectory(dir: File)

    /** Lets [body] write the photo into [tmp] (a temporary name). Does not sync or move. */
    fun writePhoto(tmp: File, body: (File) -> Unit)
    fun writeBytes(tmp: File, bytes: ByteArray)

    /** Flushes [file] to storage (fsync). */
    fun sync(file: File)

    /** Atomically renames [from] to [to], replacing [to] if it exists. */
    fun move(from: File, to: File)

    /** Flushes the folder entry itself. Returns false where the JVM or OS can't do it (best effort). */
    fun syncDirectory(dir: File): Boolean
    fun delete(file: File)

    /** Last-modified time in epoch milliseconds, or 0 if unknown. */
    fun lastModified(file: File): Long
}

object RealFileOps : FileOps {
    override fun listDirectory(dir: File): List<File> = dir.listFiles()?.toList() ?: emptyList()
    override fun readBytes(file: File): ByteArray = file.readBytes()
    override fun regularFileSize(file: File): Long =
        if (Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) Files.size(file.toPath()) else -1
    override fun isRealDirectory(dir: File): Boolean = Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS)
    override fun createDirectory(dir: File) { Files.createDirectories(dir.toPath()) }

    override fun writePhoto(tmp: File, body: (File) -> Unit) {
        tmp.createNewFile() // fails if the name is taken, so we never overwrite another file
        body(tmp)
    }

    override fun writeBytes(tmp: File, bytes: ByteArray) {
        FileOutputStream(tmp).use { it.write(bytes); it.flush(); it.fd.sync() }
    }

    override fun sync(file: File) {
        FileOutputStream(file, true).use { it.flush(); it.fd.sync() }
    }

    override fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    override fun syncDirectory(dir: File): Boolean = try {
        FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        true
    } catch (_: IOException) {
        false // Some systems (for example Windows) can't open a folder; the file moves are still atomic.
    }

    override fun delete(file: File) { Files.deleteIfExists(file.toPath()) }
    override fun lastModified(file: File): Long = file.lastModified()
}
