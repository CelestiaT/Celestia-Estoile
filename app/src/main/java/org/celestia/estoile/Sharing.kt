package org.celestia.estoile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.widget.Toast
import java.io.File
import java.util.UUID

internal object Sharing {
    fun granted() = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    fun storage(context: Context, root: File): File? {
        if (!granted() || !Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) return null
        val daily = DesktopSlots.daily(context) ?: return null
        if (root != PlasmaProfile.root(context, daily)) return null
        return Environment.getExternalStorageDirectory().takeIf { it.isDirectory && it.canRead() }
    }

    data class Export(val home: File, val id: String, val hidden: Boolean)
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("sharing", Context.MODE_PRIVATE)

    // Both offline generations expose the same HOME. Legacy test roots have separate homes.
    private fun identity(ctx: Context) = if (SystemStore.current(ctx) != null) "users"
        else DesktopSlots.daily(ctx)

    fun export(ctx: Context): Export? {
        if (InstallService.busy) return null
        val token = prefs(ctx).getString("token", null) ?: return null
        val slot = DesktopSlots.daily(ctx) ?: return null
        val identity = identity(ctx) ?: return null
        if (prefs(ctx).getString("slot", null) != identity) return null
        val home = PlasmaProfile.home(PlasmaProfile.root(ctx, slot))
        if (home.canonicalFile != home || !home.isDirectory) return null
        return Export(home, "$identity:$token", prefs(ctx).getBoolean("hidden", false))
    }

    fun configure(ctx: Context, enabled: Boolean, hidden: Boolean = false) {
        val edit = prefs(ctx).edit().clear()
        if (enabled) edit.putString("slot", requireNotNull(identity(ctx)))
            .putString("token", UUID.randomUUID().toString()).putBoolean("hidden", hidden)
        check(edit.commit())
        ctx.contentResolver.notifyChange(DocumentsContract.buildRootsUri(ctx.packageName + ".documents"), null)
    }

    fun show(activity: Activity) = with(activity) {
        val current = runCatching { export(this) }.getOrNull()
        val items = mutableListOf(
            "Android 访问 HOME · " + if (current == null) "未开启，点按开启" else "已开启，点按关闭",
            "Linux 访问 /sdcard · " + if (granted()) "已授权，管理权限" else "去授权"
        )
        if (current != null) {
            items.add("隐藏文件 · " + if (current.hidden) "停止共享" else "允许共享")
            items.add("用系统文件管理器打开 HOME")
        }
        fun confirm(message: String, action: () -> Unit) {
            SettingsDialog(this).setMessage(message)
                .setPositiveButton("继续") { _, _ -> action() }.setNegativeButton("取消", null).show()
        }
        SettingsDialog(this).setTitle("双向文件共享").setItems(items.toTypedArray()) { _, which ->
            when (which) {
                0 -> if (current == null) confirm("在系统文件选择器中提供日用 /home/celestia。获授权的应用可修改或删除文件。默认不共享隐藏文件。") {
                    configure(this, true)
                } else configure(this, false)
                1 -> confirm("所有文件访问权限允许应用及其 Linux 程序读写 Android 公共存储。关闭请在系统设置中撤销。先保存并退出桌面，权限变更后重新打开。") {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:$packageName")))
                    }.recoverCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                        .onFailure { Toast.makeText(this, "请在系统设置中管理所有文件访问权限", Toast.LENGTH_LONG).show() }
                }
                2 -> if (current!!.hidden) configure(this, true) else
                    confirm("隐藏文件可能包含私人配置和凭据。仍屏蔽 SSH、GPG、应用配置等受保护路径。更改此项会使已有文件授权失效。") {
                        configure(this, true, true)
                    }
                3 -> {
                    val uri = DocumentsContract.buildDocumentUri("$packageName.documents", current!!.id)
                    val browse = Intent(Intent.ACTION_VIEW)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                        .setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
                    // Keep the URI in the system file manager, never an arbitrary VIEW handler.
                    for (pkg in listOf("com.android.documentsui", "com.google.android.documentsui")) {
                        if (runCatching { startActivity(browse.setPackage(pkg)) }.isSuccess) return@setItems
                    }
                    runCatching {
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                            .putExtra(DocumentsContract.EXTRA_INITIAL_URI, uri), 35)
                    }.onFailure { Toast.makeText(this, "请在支持 SAF 的文件管理器中选择 Celestia-Estoile", Toast.LENGTH_LONG).show() }
                }
            }
        }.setNegativeButton("关闭", null).show()
    }
}
