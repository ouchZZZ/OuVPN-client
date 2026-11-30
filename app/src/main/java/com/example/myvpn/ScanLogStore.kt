package com.example.myvpn

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException

internal object ScanLogStore {
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "last-vpn-test.txt"))

    @Synchronized fun save(context: Context, log: ScanLog) {
        val target = file(context)
        val stream = target.startWrite()
        try {
            stream.write(log.render().toByteArray(Charsets.UTF_8))
            target.finishWrite(stream)
        } catch (e: Exception) {
            target.failWrite(stream)
            throw e
        }
    }

    @Synchronized fun read(context: Context): ByteArray? = try {
        file(context).readFully()
    } catch (_: FileNotFoundException) { null }
}