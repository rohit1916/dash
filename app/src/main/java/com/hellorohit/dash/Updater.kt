package com.hellorohit.dash

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.Settings
import org.json.JSONObject
import java.io.File

/**
 * Self-updates from the GitHub repository the app was built in.
 * Every push to GitHub builds a new Dash.apk release; Dash notices and offers it.
 */
object Updater {
    data class Release(val number: Int, val url: String)

    private val repo: String get() = BuildConfig.GITHUB_REPO
    private val myNumber: Int get() = BuildConfig.VERSION_CODE - 100

    val enabled: Boolean get() = repo.isNotBlank()

    fun check(done: (Release?) -> Unit) {
        if (!enabled) {
            done(null); return
        }
        Net.async({
            val j = JSONObject(Net.text("https://api.github.com/repos/$repo/releases/latest") ?: return@async null)
            val n = j.getString("tag_name").trimStart('v').toIntOrNull() ?: return@async null
            val assets = j.getJSONArray("assets")
            var url: String? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name").endsWith(".apk")) url = a.getString("browser_download_url")
            }
            if (n > myNumber && url != null) Release(n, url) else null
        }, done)
    }

    fun install(ctx: Context, r: Release, status: (String) -> Unit) {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            status("Allow Dash to install updates, then tap Update again")
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) {
            }
            return
        }
        status("Downloading update…")
        Net.async({
            val b = Net.bytes(r.url) ?: return@async null
            val f = File(ctx.cacheDir, "update.apk")
            f.writeBytes(b)
            f
        }) { f ->
            if (f == null) {
                status("Download failed. Check the internet connection.")
                return@async
            }
            status("Installing…")
            val uri = if (Build.VERSION.SDK_INT >= 24) Uri.parse("content://${ctx.packageName}.apk/update.apk")
            else Uri.fromFile(f)
            try {
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) {
                status("This screen couldn't open the installer")
            }
        }
    }
}

/** Hands the downloaded update file to Android's installer. */
class ApkProvider : ContentProvider() {
    private fun file(): File = File(context!!.cacheDir, "update.apk")

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        val c = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        c.addRow(arrayOf<Any>("Dash.apk", file().length()))
        return c
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
