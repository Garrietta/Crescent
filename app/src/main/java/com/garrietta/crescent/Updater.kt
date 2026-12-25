package com.garrietta.crescent

import com.garrietta.crescent.data.Prefs
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** The parts of the update check with no Android in them (unit-tested). */
object UpdateCheck {
    /** The build number in a release asset name ("Crescent-37.apk" -> 37), or null. */
    fun buildOf(assetName: String): Int? =
        Regex("""^Crescent-(\d+)\.apk$""").find(assetName.trim())?.groupValues?.get(1)?.toIntOrNull()

    fun isNewer(available: Int, installed: Long): Boolean = available > installed

    /**
     * What the release notes say has changed: their first paragraphs, without the "Built from" line
     * and what follows it. Lines somebody broke by hand run on; those of a list stay lines.
     */
    fun whatsNew(notes: String, most: Int = 4): String =
        notes.lines().map { it.trim() }.takeWhile { !it.startsWith("Built from") }.joinToString("\n")
            .split(Regex("\n{2,}")).filter { it.isNotBlank() }.take(most)
            .joinToString("\n") { it.trim().replace(Regex("\n(?![-*•] )"), " ") }
}

/**
 * In-app updates from the repository's "latest" GitHub release (the APK every push to main
 * builds). Checking reads the public releases API; installing hands the downloaded APK to the
 * system installer (PackageInstaller), which shows its own confirmation. The APK must come from
 * this app's own package and be newer than what is installed, or it is refused before the
 * installer is ever asked.
 */
object Updater {
    const val REPO = "Garrietta/Crescent"
    private const val LATEST = "https://api.github.com/repos/$REPO/releases/tags/latest"
    const val PAGE = "https://github.com/$REPO/releases/tag/latest"
    /** Background checks (keyboard / Settings opening) at most this often. */
    const val CHECK_EVERY_MS = 12L * 60 * 60 * 1000

    data class Release(
        val build: Int,
        val apkUrl: String,
        val apkName: String,
        val size: Long,
        val notes: String,
        /** SHA-256 of the file as GitHub received it; "" from a server that doesn't say. */
        val sha256: String = "",
    )

    fun installedBuild(ctx: Context): Long = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode
    } catch (_: Exception) {
        0L
    }

    /** The newest release (network: call off the main thread). */
    fun fetchLatest(): Release {
        val c = URL(LATEST).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "Crescent-keyboard")
            val code = c.responseCode
            val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code == 404) throw IOException("No release published yet")
            if (code == 403 || code == 429) throw IOException("GitHub is rate-limiting update checks - try again later")
            if (code !in 200..299) throw IOException("GitHub answered $code")
            val o = JSONObject(body)
            val assets = o.optJSONArray("assets") ?: throw IOException("The release has no files")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                val build = UpdateCheck.buildOf(name) ?: continue
                return Release(build, a.optString("browser_download_url"), name, a.optLong("size", -1L),
                    o.optString("body"), a.optString("digest").removePrefix("sha256:").takeIf { it.length == 64 } ?: "")
            }
            throw IOException("The release has no Crescent APK")
        } finally {
            c.disconnect()
        }
    }

    /** Downloads the APK into the cache (progress 0-100; [cancelled] stops it). */
    fun download(ctx: Context, r: Release, progress: (Int) -> Unit, cancelled: () -> Boolean): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { if (it.name != r.apkName) it.delete() }
        val out = File(dir, r.apkName)
        val tmp = File(dir, r.apkName + ".part")
        val c = URL(r.apkUrl).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "Crescent-keyboard")
            if (c.responseCode !in 200..299) throw IOException("GitHub answered ${c.responseCode}")
            val total = if (c.contentLengthLong > 0) c.contentLengthLong else r.size
            var done = 0L
            var last = -1
            val sum = MessageDigest.getInstance("SHA-256")
            c.inputStream.use { input ->
                tmp.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled()) throw IOException("Cancelled")
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        sum.update(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (100 * done / total).toInt()
                            if (p != last) { last = p; progress(p) }
                        }
                    }
                }
            }
            if (r.size > 0 && done != r.size) throw IOException("The download broke off")
            if (r.sha256.isNotEmpty() && sum.digest().joinToString("") { "%02x".format(it) } != r.sha256) throw IOException("The download isn't the file that was published")
            if (!tmp.renameTo(out)) throw IOException("Could not save the download")
            return out
        } finally {
            c.disconnect()
            tmp.delete()
        }
    }

    /** Null when [apk] is a newer build of this app; otherwise why it must not be installed. */
    fun verify(ctx: Context, apk: File): String? {
        val info = ctx.packageManager.getPackageArchiveInfo(apk.path, 0) ?: return "The download is not a valid APK"
        if (info.packageName != ctx.packageName) return "The download is not Crescent"
        if (info.longVersionCode <= installedBuild(ctx)) return "That build is already installed"
        return null
    }

    /** Whether Android lets Crescent install updates ("Install unknown apps" for Crescent). */
    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun allowInstallIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Hands the APK to the system installer; [UpdateReceiver] shows its confirmation and the outcome. */
    fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        params.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("crescent.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(ctx, UpdateReceiver::class.java).setAction(UpdateReceiver.ACTION)
            val pending = PendingIntent.getBroadcast(ctx, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pending.intentSender)
        }
    }
}

/** The system installer's answers: shows its confirmation screen, then records how it went. */
class UpdateReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION = "com.garrietta.crescent.UPDATE_STATUS"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    try {
                        context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        prefs.updateStatus = "Waiting for you to confirm the install"
                    } catch (e: Exception) {
                        prefs.updateStatus = "Open Crescent's settings and tap Install again"
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> prefs.updateStatus = "Updated"
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                val why = when (status) {
                    PackageInstaller.STATUS_FAILURE_ABORTED -> "Install cancelled"
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> "Install blocked by the system"
                    PackageInstaller.STATUS_FAILURE_CONFLICT -> "Install conflicts with the installed app (signed differently?)"
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This build is not compatible with the phone"
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage to install"
                    PackageInstaller.STATUS_FAILURE_INVALID -> "The download was not a valid APK"
                    else -> "Install failed"
                }
                prefs.updateStatus = if (msg.isNotBlank()) "$why ($msg)" else why
                try {
                    Toast.makeText(context, "Crescent: " + prefs.updateStatus, Toast.LENGTH_LONG).show()
                } catch (_: Exception) {
                }
            }
        }
    }
}
