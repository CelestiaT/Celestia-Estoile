package org.celestia.estoile

import android.content.Context
import android.system.Os
import java.io.File
import java.util.zip.ZipInputStream

object DebianRuntime {
    private const val LIB = "usr/lib/aarch64-linux-gnu"
    data class Shell(val argv: Array<String>, val cwd: String, val env: Array<String>)

    internal fun install(context: Context, root: File) {
        val stage = File(root.parentFile, root.name + ".installing")
        // A previous interruption may have left links. Never recurse through them.
        if (stage.exists()) discard(stage)
        check(stage.mkdir())
        ZipInputStream(context.assets.open("debian.zip").buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "links.tsv") {
                    val links = zip.readBytes().decodeToString().lines()
                    for (line in links.filter { it.isNotEmpty() }) {
                        val (path, target) = line.split('\t')
                        val link = File(stage, path)
                        require(link.normalize().startsWith(stage) && !target.startsWith("/") &&
                            File(link.parentFile, target).normalize().startsWith(stage))
                        Os.symlink(target, link.path)
                    }
                    break
                }
                val path = if (entry.isDirectory) entry.name else entry.name.substringAfter('/')
                val file = File(stage, path)
                require(file.normalize().startsWith(stage))
                if (entry.isDirectory) file.mkdirs() else {
                    file.parentFile!!.mkdirs()
                    file.outputStream().buffered().use { zip.copyTo(it) }
                    if (entry.name.startsWith("x/")) check(file.setExecutable(true, true))
                }
            }
        }
        check(File(stage,"bin/bash").canExecute() && File(stage,"var/lib/dpkg/status").length() > 0)
        check(stage.renameTo(root)) { "无法启用 Debian 目录" }
    }

    internal fun discard(file: File) {
        if (android.system.OsConstants.S_ISDIR(Os.lstat(file.path).st_mode)) {
            file.listFiles()?.forEach { discard(it) }
        }
        check(file.delete())
    }

    @Synchronized
    @JvmOverloads
    fun prepare(context: Context, admin: Boolean, desktopRoot: File? = null): Shell {
        val desktop = desktopRoot != null
        val root = desktopRoot ?: File(context.filesDir, "trixie")
        if (!desktop && !root.exists()) install(context, root)
        val home = (if (desktop) PlasmaProfile.home(root) else File(context.filesDir,"home/celestia")).apply { mkdirs() }
        val shm = File(root, "dev/shm").apply { mkdirs() }
        File(root, "home/celestia").mkdirs()
        val hook = File(root, "usr/lib/libddnatv-hook.so")
        val ld = File(root, "$LIB/ld-linux-aarch64.so.1")
        if (desktop && PlasmaProfile.managed(root)) {
            check(hook.isFile && ld.isFile && File(root, "$LIB/libc.so.6").isFile)
        } else {
            val staged = File(hook.parentFile, ".hook.new")
            context.assets.open(hook.name).use { input -> staged.outputStream().use { input.copyTo(it) } }
            check(staged.renameTo(hook))
            for (file in listOf(ld, File(root,"$LIB/libc.so.6"))) {
                check(file.canonicalFile.startsWith(root.canonicalFile))
                ElfSeccompPatch.patchFile(file)
            }
        }
        if (!desktop) GuestNameService.ensureStarted(root)
        val exec = File(context.applicationInfo.nativeLibraryDir, "libddexec.so")
        val zsh = !admin && File(root, "usr/bin/zsh").canExecute()
        val shell = File(root, if (zsh) "usr/bin/zsh" else "usr/bin/bash")
        val loginShell = if (zsh) "/usr/bin/zsh" else "/bin/bash"
        val user = if (admin) "root" else "celestia"
        val cwd = if (admin) File(root, "root") else home
        val guestHome = if (admin) "/root" else "/home/celestia"
        val storage = if (desktop && !admin) Sharing.storage(context, root) else null
        val binds = "$shm:/dev/shm|$home:/home/celestia|/proc/self/fd:/dev/fd" +
            (storage?.let { "|$it:/sdcard|$it:$it" } ?: "")
        val env = mutableListOf(
            "DDNATV_ROOT=$root", "DDNATV_EXEC=$exec", "DDNATV_REAL_EXE=$shell",
            "DDNATV_HOSTNAME=estoile", "DDNATV_BINDS=$binds", "LD_PRELOAD=$hook",
            "HOME=$guestHome", "PWD=$guestHome", "USER=$user", "LOGNAME=$user", "SHELL=$loginShell",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "LANG=C.UTF-8", "TERM=xterm-256color", "TZ=${java.util.TimeZone.getDefault().id}",
            "PS1=$user@estoile:\\w\\\$ "
        )
        if (!admin) env.add("DDNATV_USER=app")
        return Shell(arrayOf(exec.path, ld.path, ld.path, "--library-path",
            "$root/$LIB:$root/usr/lib", "--argv0", shell.name, shell.path, "-i"), cwd.path, env.toTypedArray())
    }
}
