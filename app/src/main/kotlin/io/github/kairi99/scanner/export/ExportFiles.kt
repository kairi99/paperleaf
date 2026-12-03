// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.export

import java.io.File
import java.nio.file.Files
import java.util.UUID

/** Temporary export folders under cacheDir/exports/<uuid>/. [clock] returns epoch millis. */
class ExportFiles(private val cacheDir: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val root get() = File(cacheDir, "exports")

    fun newSession(): File = File(root, UUID.randomUUID().toString()).also { it.mkdirs() }

    /** Deletes session folders untouched for over 24 hours, except the newest. Never follows symlinks; failures are ignored. */
    fun cleanOld() {
        try {
            val dirs = root.listFiles { f -> f.isDirectory && !Files.isSymbolicLink(f.toPath()) } ?: return
            val newest = dirs.maxByOrNull { it.lastModified() }
            val limit = clock() - 24L * 60 * 60 * 1000
            for (d in dirs) if (d != newest && d.lastModified() < limit) deleteTree(d)
        } catch (_: Exception) {
        }
    }

    private fun deleteTree(f: File) {
        if (f.isDirectory && !Files.isSymbolicLink(f.toPath())) f.listFiles()?.forEach(::deleteTree)
        f.delete()
    }
}
