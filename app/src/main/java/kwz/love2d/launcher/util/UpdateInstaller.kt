package kwz.love2d.launcher.util

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kwz.love2d.launcher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object UpdateInstaller {

    private const val MAX_APK_BYTES = 512L * 1024L * 1024L
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

    fun downloadAndInstall(activity: Activity, downloadUrl: String) {
        if (!downloadUrl.startsWith("https://", ignoreCase = true)) {
            Toast.makeText(activity, R.string.update_download_failed, Toast.LENGTH_LONG).show()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            )
            activity.startActivity(settingsIntent)
            Toast.makeText(
                activity,
                R.string.update_install_permission_required,
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val lifecycleOwner = activity as? LifecycleOwner
        if (lifecycleOwner == null) {
            Toast.makeText(activity, R.string.update_download_failed, Toast.LENGTH_LONG).show()
            return
        }

        Toast.makeText(activity, R.string.update_download_started, Toast.LENGTH_SHORT).show()
        lifecycleOwner.lifecycleScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    downloadApk(activity.cacheDir, downloadUrl)
                }
                val apkUri = FileProvider.getUriForFile(
                    activity,
                    "${activity.packageName}.fileprovider",
                    apk
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, APK_MIME_TYPE)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(installIntent)
            } catch (error: Exception) {
                Toast.makeText(
                    activity,
                    activity.getString(
                        R.string.update_download_failed_details,
                        error.message ?: error.javaClass.simpleName
                    ),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun downloadApk(cacheDirectory: File, downloadUrl: String): File {
        val updateDirectory = File(cacheDirectory, "updates")
        check(updateDirectory.exists() || updateDirectory.mkdirs()) {
            "Could not create the update cache"
        }
        val temporaryFile = File(updateDirectory, "kristal-launcher-update.apk.part")
        val apkFile = File(updateDirectory, "kristal-launcher-update.apk")
        val connection = URL(downloadUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.useCaches = false
        connection.setRequestProperty("User-Agent", "KristalLauncher updater")
        connection.setRequestProperty("Accept", "application/octet-stream")

        try {
            val responseCode = connection.responseCode
            require(connection.url.protocol.equals("https", ignoreCase = true)) {
                "The download redirected to an insecure URL"
            }
            require(responseCode in 200..299) {
                "GitHub returned HTTP $responseCode"
            }
            val expectedLength = connection.contentLengthLong
            require(expectedLength <= MAX_APK_BYTES || expectedLength < 0L) {
                "The APK is larger than the allowed download size"
            }

            var totalBytes = 0L
            connection.inputStream.buffered().use { input ->
                FileOutputStream(temporaryFile).buffered().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        totalBytes += count
                        require(totalBytes <= MAX_APK_BYTES) {
                            "The APK is larger than the allowed download size"
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }
            require(totalBytes >= 4L) { "The downloaded file is empty" }
            val header = ByteArray(4)
            temporaryFile.inputStream().use { input ->
                require(input.read(header) == header.size &&
                    header[0] == 0x50.toByte() &&
                    header[1] == 0x4b.toByte()
                ) {
                    "GitHub did not return a valid APK archive"
                }
            }
            if (apkFile.exists()) apkFile.delete()
            check(temporaryFile.renameTo(apkFile)) { "Could not prepare the APK for installation" }
            return apkFile
        } catch (error: Exception) {
            temporaryFile.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }
}
