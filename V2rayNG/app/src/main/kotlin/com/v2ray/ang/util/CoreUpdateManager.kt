package com.v2ray.ang.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.tencent.mmkv.MMKV
import com.v2ray.ang.AppConfig
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.service.V2RayServiceManager
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

data class ReleaseInfo(
    val tagName: String,
    val title: String,
    val changelog: String,
    val publishedAt: String,
    val apkUrl: String?,
    val apkName: String?,
    val isNewer: Boolean
)

object CoreUpdateManager {
    private const val CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L
    private val settingsStorage by lazy { MMKV.mmkvWithID(MmkvManager.ID_SETTING, MMKV.MULTI_PROCESS_MODE) }

    fun isAutoCheckEnabled(): Boolean =
        settingsStorage?.decodeBool(AppConfig.PREF_AUTO_UPDATE_CORE, true) ?: true

    fun setAutoCheckEnabled(enabled: Boolean) {
        settingsStorage?.encode(AppConfig.PREF_AUTO_UPDATE_CORE, enabled)
    }

    fun shouldAutoCheckNow(): Boolean {
        if (!isAutoCheckEnabled()) return false
        val last = settingsStorage?.decodeLong(AppConfig.PREF_LAST_UPDATE_CHECK, 0L) ?: 0L
        return System.currentTimeMillis() - last >= CHECK_INTERVAL_MS
    }

    fun primaryAbi(): String = Build.SUPPORTED_ABIS.firstOrNull() ?: "universal"

    private fun openWithFallback(context: Context, urlStr: String, timeoutMs: Int = 20000): HttpURLConnection {
        val httpPort = Utils.parseInt(settingsStorage?.decodeString(AppConfig.PREF_HTTP_PORT), AppConfig.PORT_HTTP.toInt())
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", httpPort))
        val url = URL(urlStr)

        // When VPN/Proxy is running, prefer the local HTTP proxy first so censored networks succeed fast.
        val order = if (V2RayServiceManager.isRunning()) listOf(proxy, null) else listOf(null, proxy)
        var lastException: Exception? = null
        for (p in order) {
            try {
                val conn = (if (p != null) url.openConnection(p) else url.openConnection()) as HttpURLConnection
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "MahsaNG-M3/${BuildConfig.VERSION_NAME}")
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                if (conn.responseCode in 200..299) {
                    return conn
                }
                conn.disconnect()
            } catch (e: Exception) {
                lastException = e
            }
        }
        throw lastException ?: IllegalStateException("Unable to reach $urlStr")
    }

    fun checkLatestRelease(context: Context): ReleaseInfo? {
        return try {
            val conn = openWithFallback(context, AppConfig.GITHUB_RELEASES_API)
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            settingsStorage?.encode(AppConfig.PREF_LAST_UPDATE_CHECK, System.currentTimeMillis())

            val json = JSONObject(body)
            val tagName = json.optString("tag_name")
            val name = json.optString("name", tagName)
            val changelog = json.optString("body")
            val publishedAt = json.optString("published_at")
            val assets = json.optJSONArray("assets")

            val abis = Build.SUPPORTED_ABIS.toList() + listOf("universal")
            var chosenUrl: String? = null
            var chosenName: String? = null

            if (assets != null) {
                outer@ for (abi in abis) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val assetName = asset.optString("name")
                        if (assetName.endsWith(".apk") && assetName.contains(abi, ignoreCase = true)) {
                            chosenUrl = asset.optString("browser_download_url")
                            chosenName = assetName
                            break@outer
                        }
                    }
                }
                if (chosenUrl == null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val assetName = asset.optString("name")
                        if (assetName.endsWith(".apk")) {
                            chosenUrl = asset.optString("browser_download_url")
                            chosenName = assetName
                            break
                        }
                    }
                }
            }

            val normalizedRemote = tagName.removePrefix("v")
            val normalizedLocal = BuildConfig.VERSION_NAME.removePrefix("v")
            val isNewer = normalizedRemote.isNotBlank() && normalizedRemote != normalizedLocal

            ReleaseInfo(
                tagName = tagName,
                title = name,
                changelog = changelog,
                publishedAt = publishedAt,
                apkUrl = chosenUrl,
                apkName = chosenName,
                isNewer = isNewer
            )
        } catch (_: Exception) {
            null
        }
    }

    fun downloadApk(context: Context, urlStr: String, onProgress: (Int) -> Unit): File {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val tmpFile = File(updatesDir, "mahsang_update.apk.tmp")
        val targetFile = File(updatesDir, "mahsang_update.apk")

        val conn = openWithFallback(context, urlStr, timeoutMs = 45000)
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            FileOutputStream(tmpFile).use { output ->
                val buffer = ByteArray(16 * 1024)
                var downloaded = 0L
                var lastPct = -1
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    downloaded += read
                    if (total > 0) {
                        val pct = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                }
            }
        }
        conn.disconnect()
        if (targetFile.exists()) targetFile.delete()
        tmpFile.renameTo(targetFile)
        return targetFile
    }

    fun installApk(context: Context, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            return
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun updateGeoAssets(context: Context): Boolean {
        val extDir = File(Utils.userAssetPath(context)).apply { mkdirs() }
        val geoFiles = listOf("geosite.dat", "geoip.dat")
        return try {
            for (fileName in geoFiles) {
                val tmp = File(extDir, "$fileName.tmp")
                val dest = File(extDir, fileName)
                val conn = openWithFallback(context, AppConfig.geoUrl + fileName, timeoutMs = 45000)
                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { output ->
                        input.copyTo(output)
                    }
                }
                conn.disconnect()
                if (tmp.length() > 1024) {
                    if (dest.exists()) dest.delete()
                    tmp.renameTo(dest)
                } else {
                    tmp.delete()
                    return false
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
