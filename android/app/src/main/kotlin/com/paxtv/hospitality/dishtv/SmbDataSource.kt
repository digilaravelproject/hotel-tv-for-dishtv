package com.paxtv.hospitality.dishtv

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import java.io.IOException
import java.util.Properties

class SmbDataSource : BaseDataSource(/* isNetwork = */ true) {
    private var smbFile: SmbRandomAccessFile? = null
    private var currentUri: Uri? = null
    private var bytesRemaining: Long = 0
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        currentUri = dataSpec.uri
        var rawUrl = dataSpec.uri.toString().replace("\\", "/")
        if (rawUrl.startsWith("//")) {
            rawUrl = "smb:$rawUrl"
        }

        val props = Properties().apply {
            setProperty("jcifs.smb.client.enableSMB2", "true")
            setProperty("jcifs.smb.client.dfs.disabled", "true")
            setProperty("jcifs.smb.client.responseTimeout", "10000")
            setProperty("jcifs.smb.client.soTimeout", "10000")
        }
        val baseCtx: CIFSContext = BaseContext(PropertyConfiguration(props))
        val userInfo = dataSpec.uri.userInfo
        val ctx: CIFSContext = if (!userInfo.isNullOrEmpty()) {
            val parts = userInfo.split(":", limit = 2)
            val user = parts[0]
            val pass = if (parts.size > 1) parts[1] else ""
            baseCtx.withCredentials(NtlmPasswordAuthenticator("", user, pass))
        } else {
            baseCtx.withGuestCrendentials()
        }

        val cleanUrl = if (!userInfo.isNullOrEmpty()) {
            rawUrl.replace("$userInfo@", "")
        } else {
            rawUrl
        }

        val raf = try {
            SmbRandomAccessFile(SmbFile(cleanUrl, ctx), "r")
        } catch (e: Exception) {
            if (userInfo.isNullOrEmpty()) {
                SmbRandomAccessFile(SmbFile(cleanUrl, baseCtx.withAnonymousCredentials()), "r")
            } else {
                throw e
            }
        }
        val totalLen = raf.length()
        if (dataSpec.position > totalLen) {
            raf.close()
            throw IOException("Position out of range")
        }
        raf.seek(dataSpec.position)
        smbFile = raf

        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else {
            totalLen - dataSpec.position
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val toRead = minOf(length.toLong(), bytesRemaining).toInt()
        val read = smbFile?.read(buffer, offset, toRead) ?: -1
        if (read <= 0) return C.RESULT_END_OF_INPUT
        bytesRemaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        try {
            smbFile?.close()
        } catch (_: Exception) {
        } finally {
            smbFile = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    class Factory : DataSource.Factory {
        override fun createDataSource(): DataSource = SmbDataSource()
    }
}
