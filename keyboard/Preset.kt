// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.core.data

import com.osfans.trime.util.appContext
import java.io.File
import java.util.zip.ZipInputStream

/** Seed the bundled configuration once, without replacing user files on updates. */
internal object Preset {
    fun install() {
        val root = UserDataManager.userDataDir.canonicalFile
        val marker = File(root, "default.custom.yaml")
        if (marker.exists() || File(root, "installation.yaml").exists()) return
        root.mkdirs()
        val config = File(root, ".preset-default.part")
        ZipInputStream(appContext.assets.open("preset.zip").buffered()).use { stream ->
            while (true) {
                val entry = stream.nextEntry ?: break
                val file = File(root, entry.name).canonicalFile
                require(file.path.startsWith(root.path + File.separator))
                if (entry.isDirectory || file.exists()) continue
                file.parentFile?.mkdirs()
                val temp = if (file == marker) config else File(file.parentFile, "." + file.name + ".preset-part")
                temp.outputStream().buffered().use { stream.copyTo(it) }
                if (file != marker && !file.exists()) check(temp.renameTo(file))
            }
        }
        if (!marker.exists()) check(config.renameTo(marker))
    }
}
