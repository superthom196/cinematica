package io.github.superthom196.cinematica.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Why an update did not happen, in words to show. */
class UpdateFailed(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Downloads the server's APK into the app's cache and installs it over this app through a
 * PackageInstaller session. Android asks the owner to confirm (the first time, it also asks for
 * Cinematica to be allowed to install apps); the system then replaces the app and closes it, and
 * [AppReplacedReceiver] opens it again.
 */
class ApkUpdater(context: Context) {
    private val context = context.applicationContext

    /** [onInstalling] is called once the file is down and Android's installer has it. */
    suspend fun update(url: String, size: Long, onProgress: (Float) -> Unit, onInstalling: () -> Unit) {
        // Installing from an app is allowed per app; the first time, the owner switches it on in Android's own screen.
        if (!context.packageManager.canRequestPackageInstalls()) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (error: Exception) {
                throw UpdateFailed("Allow Cinematica to install apps in the TV's settings, then press Update again.", error)
            }
            throw UpdateFailed("Allow Cinematica to install apps, then come back and press Update again.")
        }
        val apk = withContext(Dispatchers.IO) {
            File(context.cacheDir, "update").apply { deleteRecursively(); mkdirs() }.resolve("cinematica.apk")
                .also { download(url, it, size, onProgress) }
        }
        try {
            onInstalling()
            install(apk)
        } finally {
            apk.delete()
        }
    }

    private fun download(url: String, target: File, size: Long, onProgress: (Float) -> Unit) {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 30_000
            if (connection.responseCode != 200) {
                throw UpdateFailed("The server couldn't give the update file (it answered ${connection.responseCode}).")
            }
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: size
            var done = 0L
            var shown = -1
            connection.inputStream.use { input ->
                target.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        // Whole percents only: a 60 MB file is a thousand reads.
                        val percent = if (total > 0) (done * 100 / total).toInt() else -1
                        if (percent != shown) { shown = percent; onProgress(percent / 100f) }
                    }
                }
            }
            if (total > 0 && done != total) throw UpdateFailed("The download was cut short. Try again.")
        } catch (error: IOException) {
            throw UpdateFailed("The update couldn't be downloaded: ${error.message ?: "the connection failed"}.", error)
        } finally {
            connection.disconnect()
        }
    }

    /** Hands the APK to the system's installer and waits for its verdict; on success the system closes this app before it returns. */
    private suspend fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(apk.length())
            // An update of an app by the app that installed it can go without a prompt on Android 12 and later.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val action = "${context.packageName}.UPDATE_STATUS"
        suspendCancellableCoroutine { done ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                        PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                            // Android wants the owner's yes: its confirm screen is started from here.
                            val confirm = if (Build.VERSION.SDK_INT >= 33) {
                                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                            } else {
                                @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                            }
                            confirm?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                        PackageInstaller.STATUS_SUCCESS -> {
                            context.unregisterReceiver(this)
                            done.resume(Unit)
                        }
                        else -> {
                            context.unregisterReceiver(this)
                            val why = if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                                "The update was cancelled."
                            } else {
                                "Android wouldn't install the update${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)?.let { ": $it" }.orEmpty()}."
                            }
                            done.resumeWithException(UpdateFailed(why))
                        }
                    }
                }
            }
            ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            done.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }
            try {
                AppReplacedReceiver.expect(context)
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    apk.inputStream().use { input ->
                        session.openWrite("cinematica.apk", 0, apk.length()).use { out ->
                            input.copyTo(out)
                            session.fsync(out)
                        }
                    }
                    // The status comes back as a broadcast to this app, which has to be mutable for the system to fill it in.
                    val pending = PendingIntent.getBroadcast(
                        context, id, Intent(action).setPackage(context.packageName),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    )
                    session.commit(pending.intentSender)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                runCatching { context.unregisterReceiver(receiver) }
                done.resumeWithException(UpdateFailed("Android wouldn't start the install: ${error.message ?: error::class.simpleName}.", error))
            }
        }
    }
}

/**
 * Opens the app again after the system has replaced it with an update that Cinematica itself
 * started (and only then: an install from a computer leaves the app closed). Declared in the
 * manifest for MY_PACKAGE_REPLACED. Android may refuse to open a screen from the background; then
 * the app is opened from the launcher as usual.
 */
class AppReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val asked = prefs.getLong(KEY, 0)
        prefs.edit().remove(KEY).apply()
        if (System.currentTimeMillis() - asked > EXPECTED_FOR_MS) return
        context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.let { runCatching { context.startActivity(it) } }
    }

    companion object {
        private const val PREFS = "cinematica_update"
        private const val KEY = "installing_since"
        private const val EXPECTED_FOR_MS = 10 * 60_000L

        /** Note that the replacement about to happen is Cinematica's own doing. */
        fun expect(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY, System.currentTimeMillis()).apply()
        }
    }
}
