package com.example.honortvnav

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object ApkDownloader {

    fun downloadAndInstall(
        context: Context,
        urlStr: String,
        fileName: String,
        onProgress: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        Thread {
            try {
                val apkDir = File(context.cacheDir, "apks").apply { if (!exists()) mkdirs() }
                val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_") + ".apk"
                val outFile = File(apkDir, safeName)

                // 新增：支持直接释放 APK 内置的离线安装包
                if (urlStr.startsWith("asset://")) {
                    val assetName = urlStr.removePrefix("asset://")
                    onProgress("正在释放内置安装包: $fileName ...")
                    context.assets.open(assetName).use { input ->
                        outFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    onProgress("释放完成，正在调起安装器...")
                    installApk(context, outFile)
                    return@Thread
                }

                onProgress("正在连接下载: $fileName ...")
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15000
                    readTimeout = 30000
                    setRequestProperty("User-Agent", "HonorTVNav/1.0")
                }
                if (conn.responseCode !in 200..299) throw RuntimeException("HTTP ${conn.responseCode}")
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    outFile.outputStream().use { output ->
                        val buf = ByteArray(8192)
                        var downloaded = 0L
                        var lastPct = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            if (total > 0) {
                                val pct = ((downloaded * 100) / total).toInt()
                                if (pct != lastPct && pct % 5 == 0) {
                                    lastPct = pct
                                    onProgress("下载中 $fileName ($pct%)")
                                }
                            }
                        }
                    }
                }
                conn.disconnect()
                onProgress("下载完成，正在调起安装器...")
                installApk(context, outFile)
            } catch (t: Throwable) {
                onError("处理失败: ${t.message}")
            }
        }.start()
    }

    private fun installApk(context: Context, apkFile: File) {
        val uri: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        } else {
            Uri.fromFile(apkFile)
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }
}
