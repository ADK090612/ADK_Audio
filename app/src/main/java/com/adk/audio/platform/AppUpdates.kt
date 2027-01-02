package com.adk.audio.platform

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.adk.audio.BuildConfig
import com.adk.audio.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal fun updateSourcePath(path: String) =
    listOf("app/src/main/", "app/src/debug/", "app/src/release/", "app/keepRules/").any(path::startsWith) ||
        path in setOf("app/build.gradle.kts", "build.gradle.kts", "settings.gradle.kts", "gradle.properties",
            "gradle/libs.versions.toml", "gradle/wrapper/gradle-wrapper.properties")

internal fun sourceTreeHash(tree: JSONObject): String {
    require(!tree.optBoolean("truncated"))
    val entries = tree.getJSONArray("tree")
    val manifest = (0 until entries.length()).map { entries.getJSONObject(it) }
        .filter { it.optString("type") == "blob" && updateSourcePath(it.getString("path")) }
        .sortedBy { it.getString("path") }
        .joinToString("") { it.getString("path") + ":" + it.getString("sha") + "\n" }
    require(manifest.isNotBlank())
    return MessageDigest.getInstance("SHA-256").digest(manifest.toByteArray())
        .joinToString("") { "%02x".format(it) }
}

internal data class UpdateAsset(val url: String, val digest: String?, val version: String)
internal data class AppUpdateState(
    val busy: Boolean = false, val message: Int? = null, val remoteVersion: String? = null,
    val asset: UpdateAsset? = null, val ready: File? = null, val progress: Float? = null,
    val sourceMatches: Boolean? = null,
    val downloadedBytes: Long = 0L, val totalBytes: Long? = null
)

internal class AppUpdates(private val context: Context, private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow(AppUpdateState())
    val state = mutable.asStateFlow()

    fun check() {
        if (mutable.value.busy) return
        mutable.value = AppUpdateState(busy = true, message = R.string.update_checking)
        scope.launch {
            try {
                mutable.value = withContext(Dispatchers.IO) {
                    // Public raw files are not subject to the unauthenticated REST API quota.
                    val stamp = System.currentTimeMillis()
                    val text = text("$RAW/main/app/build.gradle.kts?check=$stamp")
                    val code = Regex("versionCode\\s*=\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toInt() ?: error("versionCode")
                    val version = Regex("versionName\\s*=\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1) ?: error("versionName")
                    val manifest = optionalJson("$RAW/main/app-update.json?check=$stamp")
                    val matching = manifest.optInt("versionCode", -1) == code && manifest.optString("versionName") == version
                    val publishedHash = manifest.optString("sourceHash").takeIf { matching && it.matches(Regex("[a-f0-9]{64}")) }
                    val same = publishedHash?.let { it == BuildConfig.SOURCE_HASH }
                    val publishedUrl = manifest.optString("apkUrl").takeIf { matching && it.startsWith("$REPOSITORY/releases/download/") && it.endsWith(".apk", true) }
                    val manifestAsset = publishedUrl?.takeIf { code > BuildConfig.VERSION_CODE }?.let {
                        UpdateAsset(it, manifest.optString("sha256").takeIf { hash -> hash.matches(Regex("[a-f0-9]{64}")) }?.let { hash -> "sha256:$hash" }, version)
                    }
                    // Older repository revisions may not yet have the raw manifest. A REST
                    // failure must not discard a successful raw version-file comparison.
                    val release = if (matching) JSONObject() else optionalJson("$API/releases/latest")
                    val tag = release.optString("tag_name").removePrefix("v")
                    val assets = release.optJSONArray("assets")
                    val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
                        .firstOrNull { it.optString("name").endsWith(".apk", true) &&
                            it.optString("browser_download_url").startsWith("$REPOSITORY/releases/download/") }
                    // A source-only commit never offers an older release as its update.
                    val releaseAsset = if (code > BuildConfig.VERSION_CODE && tag == version && apk != null)
                        UpdateAsset(apk.getString("browser_download_url"), apk.optString("digest").takeIf { it.startsWith("sha256:") }, version) else null
                    AppUpdateState(message = if (code > BuildConfig.VERSION_CODE) R.string.update_available else R.string.update_current,
                        remoteVersion = version, asset = manifestAsset ?: releaseAsset, sourceMatches = same)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutable.value = AppUpdateState(message = R.string.update_check_failed) }
        }
    }

    fun download() {
        val before = mutable.value
        val asset = before.asset ?: return
        if (before.busy) return
        mutable.value = before.copy(busy = true, message = R.string.update_downloading, ready = null,
            progress = null, downloadedBytes = 0L, totalBytes = null)
        scope.launch {
            val target = File(context.cacheDir, "updates/update.apk")
            try {
                withContext(Dispatchers.IO) {
                    target.parentFile!!.mkdirs()
                    val connection = connection(asset.url)
                    try {
                        check(connection.responseCode == 200)
                        val expected = connection.contentLengthLong
                        require(expected <= MAX_APK)
                        mutable.value = mutable.value.copy(totalBytes = expected.takeIf { it > 0 },
                            progress = if (expected > 0) 0f else null)
                        connection.inputStream.use { input -> target.outputStream().use { output ->
                            val buffer = ByteArray(32768)
                            var count = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                count += read
                                require(count <= MAX_APK)
                                output.write(buffer, 0, read)
                                mutable.value = mutable.value.copy(downloadedBytes = count,
                                    progress = if (expected > 0) (count.toFloat() / expected).coerceIn(0f, 1f) else null)
                            }
                            check(count > 0 && (expected < 0 || count == expected))
                        } }
                    } finally { connection.disconnect() }
                    mutable.value = mutable.value.copy(message = R.string.update_verifying, progress = 1f)
                    asset.digest?.let { expected ->
                        val digest = MessageDigest.getInstance("SHA-256")
                        target.inputStream().use { input ->
                            val buffer = ByteArray(32768)
                            while (true) { val size = input.read(buffer); if (size < 0) break; digest.update(buffer, 0, size) }
                        }
                        check("sha256:" + digest.digest().joinToString("") { "%02x".format(it) } == expected)
                    }
                    verify(target, asset.version)
                }
                mutable.value = before.copy(message = R.string.update_ready, ready = target,
                    progress = null, downloadedBytes = 0L, totalBytes = null)
            } catch (e: CancellationException) {
                target.delete()
                mutable.value = before.copy(ready = null, progress = null, downloadedBytes = 0L, totalBytes = null)
                throw e
            } catch (_: Exception) {
                target.delete()
                mutable.value = before.copy(message = R.string.update_download_failed, ready = null,
                    progress = null, downloadedBytes = 0L, totalBytes = null)
            }
        }
    }

    @Suppress("DEPRECATION")
    internal fun verify(file: File, expectedVersion: String) {
        val pm = context.packageManager
        val installed = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val archive = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES) ?: error("APK")
        check(archive.packageName == context.packageName && archive.longVersionCode > installed.longVersionCode)
        check(archive.versionName == expectedVersion)
        val current = installed.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
        val incoming = archive.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
        check(current.isNotEmpty() && current == incoming)
    }

    fun install() {
        val ready = mutable.value.ready ?: return
        try {
            verify(ready, mutable.value.asset?.version ?: return)
            if (!context.packageManager.canRequestPackageInstalls()) {
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                mutable.value = mutable.value.copy(message = R.string.update_allow_install)
                return
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", ready)
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { mutable.value = mutable.value.copy(message = R.string.update_download_failed, ready = null) }
    }

    private fun connection(url: String): HttpURLConnection {
        require(URL(url).protocol == "https")
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 20000
            useCaches = false
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", BuildConfig.BUILD_NUMBER)
            setRequestProperty("Accept", "application/vnd.github+json")
        }
    }

    private fun json(url: String, optional: Boolean = false): JSONObject {
        val connection = connection(url)
        try {
            val status = connection.responseCode
            if (optional && status == 404) return JSONObject()
            check(status == 200)
            return connection.inputStream.bufferedReader().use { reader ->
                val text = reader.readText()
                require(text.length < 8_000_000)
                JSONObject(text)
            }
        } finally { connection.disconnect() }
    }

    private fun optionalJson(url: String): JSONObject = try { json(url, optional = true) }
    catch (e: CancellationException) { throw e }
    catch (_: Exception) { JSONObject() }

    private fun text(url: String): String {
        val connection = connection(url)
        try {
            check(connection.responseCode == 200)
            return connection.inputStream.bufferedReader().use { it.readText().also { value -> require(value.length < 1_000_000) } }
        } finally { connection.disconnect() }
    }

    companion object {
        private const val API = "https://api.github.com/repos/ADK090612/ADK_Audio"
        private const val RAW = "https://raw.githubusercontent.com/ADK090612/ADK_Audio"
        const val REPOSITORY = "https://github.com/ADK090612/ADK_Audio"
        private const val MAX_APK = 150L * 1024 * 1024
    }
}
