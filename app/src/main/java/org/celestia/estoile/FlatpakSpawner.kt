// Adapted from DroidDeck effe93d04 (GPL-3.0), ARM64 NativeGuest only.
package org.celestia.estoile

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

internal class FlatpakSpawner(private val context: Context, private val desktop: File,
                             private val mounts: String) : AutoCloseable {
    private val base = File(context.cacheDir, "flatpak")
    private val active = java.util.concurrent.ConcurrentHashMap.newKeySet<LocalSocket>()
    private val server: LocalServerSocket
    private val seq = AtomicInteger()
    private val TAG = "EstoileFlatpak"
    @Volatile private var closed = false
    init {
        if (base.exists()) DebianRuntime.discard(base)
        check(base.mkdir())
        server = LocalServerSocket(context.packageName + ".bwrap")
        Thread({
            while (!closed) {
                val client = try { server.accept() } catch (_: IOException) { break }
                active.add(client)
                if (closed) { client.close(); break }
                Thread({
                    try { serve(client) } finally { active.remove(client) }
                }, "flatpak-worker").start()
            }
        }, "flatpak-listener").start()
    }

    override fun close() {
        closed = true
        runCatching { server.close() }
        active.forEach { runCatching { it.close() } }
    }

    private fun serve(client: LocalSocket) {
        val id = seq.incrementAndGet()
        val dir = File(base, id.toString())
        client.use {
            val out = DataOutputStream(client.outputStream)
            try {
                val peer = client.peerCredentials
                if (peer.uid != Process.myUid()) {
                    Log.w(TAG, "refused a sandbox for uid ${peer.uid}")
                    return
                }
                val input = DataInputStream(client.inputStream)
                val kind = input.readUnsignedByte()
                val size = input.readInt()
                require(size in 1..8 * 1024 * 1024)
                val body = ByteArray(size).also { input.readFully(it) }
                if (kind != 'R'.code) return
                val request = JSONObject(String(body, Charsets.UTF_8))
                val plan = plan(request, dir)
                run(plan, client, out)
            } catch (e: Exception) {
                Log.e(TAG, "sandbox $id", e)
                runCatching {
                    frame(out, 'E', (e.message ?: e.toString()).toByteArray())
                    frame(out, 'X', "1".toByteArray())
                }
            } finally {
                runCatching { if (dir.exists()) DebianRuntime.discard(dir) }
                    .onFailure { Log.w(TAG, "Cannot clean up Flatpak session", it) }
            }
        }
    }

    class Plan(
        val root: File, val binds: List<Bind>, val cwd: String, val argv: List<String>, val env: Map<String, String>,
        val envTool: String = "/usr/bin/env",
    )

    data class Bind(val host: String, val guest: String) {
        companion object {
            fun parse(spec: String): Bind {
                val colon = spec.indexOf(':')
                return if (colon < 0) Bind(spec, spec) else Bind(spec.substring(0, colon), spec.substring(colon + 1))
            }
        }
    }

    internal fun under(path: String, dir: String): Boolean =
        dir == "/" || path == dir || path.startsWith(if (dir.endsWith("/")) dir else "$dir/")

    internal fun hostPath(sessionBinds: List<Bind>, rootfs: String, guest: String): String {
        val bind = sessionBinds.filter { under(guest, it.guest) }.maxByOrNull { it.guest.length }
            ?: return rootfs.trimEnd('/') + guest
        val rest = guest.substring(bind.guest.length).trimStart('/')
        return if (rest.isEmpty()) bind.host else bind.host.trimEnd('/') + "/" + rest
    }

    internal fun bindsFor(sessionBinds: List<Bind>, rootfs: String, src: String, dest: String): List<Bind> {
        val out = ArrayList<Bind>()
        out.add(Bind(hostPath(sessionBinds, rootfs, src), dest))
        for (b in sessionBinds.sortedBy { it.guest.length }) {
            if (b.guest != src && under(b.guest, src)) {
                out.add(Bind(b.host, (dest.trimEnd('/') + "/" + b.guest.substring(src.length).trimStart('/'))))
            }
        }
        return out
    }

    private fun plan(request: JSONObject, dir: File): Plan {
        val rootfs = desktop.path
        val session = mounts.split('|').filter { it.isNotBlank() }.map { Bind.parse(it) } +
            listOf("/proc", "/sys", "/dev").map { Bind(it, it) }
        val root = File(dir, "root").apply { mkdirs() }
        val binds = ArrayList<Bind>()
        var scratch = 0
        fun addBind(b: Bind) {
            binds.removeAll { it.guest == b.guest }
            binds.add(b)
        }
        fun coveringBind(dest: String) = binds.filter { under(dest, it.guest) }.maxByOrNull { it.guest.length }
        fun newScratch(): File = File(dir, "x${scratch++}")
        fun writable(dest: String): File? {
            val cover = coveringBind(dest) ?: return inRoot(root, dest)
            if (!under(cover.host, dir.path)) return null
            return inRoot(File(cover.host), dest.substring(cover.guest.length))
        }
        val ops = request.getJSONArray("ops")
        for (i in 0 until ops.length()) {
            val op = ops.getJSONObject(i)
            val dest = op.optString("dest")
            require(dest.startsWith("/") && ".." !in dest.split('/') && '|' !in dest)

            when (op.getString("t")) {
                "bind" -> {
                    val src = op.getString("src")
                    require(src.startsWith("/") && ".." !in src.split('/') && '|' !in src)
                    val all = bindsFor(session, rootfs, src, dest)
                    if (!File(all.first().host).exists()) {
                        if (!op.optBoolean("try")) Log.w(TAG, "sandbox source $src is missing; left out")
                        continue
                    }
                    all.forEach { addBind(it) }
                }
                "proc" -> bindsFor(session, rootfs, "/proc", dest).forEach { addBind(it) }
                "dev" -> bindsFor(session, rootfs, "/dev", dest).forEach { addBind(it) }
                "dir" -> {
                    val perms = op.optInt("perms", 0x1ed)
                    val here = writable(dest)
                    when {
                        op.optBoolean("empty") && coveringBind(dest) != null ->
                            addBind(Bind(newScratch().apply { mkdirs(); chmod(this, perms) }.path, dest))
                        here != null && (here.isDirectory || here.mkdirs()) -> chmod(here, perms)
                        File(hostPath(binds, root.path, dest)).isDirectory -> {}
                        else -> addBind(Bind(newScratch().apply { mkdirs(); chmod(this, perms) }.path, dest))
                    }
                }
                "file" -> {
                    val data = Base64.decode(op.getString("data"), Base64.DEFAULT)
                    val here = writable(dest)
                    val f = if (here != null && here.parentFile?.let { it.isDirectory || it.mkdirs() } == true) here
                            else newScratch().also { addBind(Bind(it.path, dest)) }
                    f.writeBytes(data)
                    chmod(f, op.optInt("perms", 0x1b6))
                }
                "symlink" -> {
                    val target = op.getString("target")
                    val link = writable(dest)
                    if (link != null) {
                        link.parentFile?.mkdirs()
                        if (!Files.isSymbolicLink(link.toPath()) && !link.exists()) Files.createSymbolicLink(link.toPath(), java.nio.file.Paths.get(target))
                    } else {
                        val abs = if (target.startsWith("/")) target else normalize(dest.substringBeforeLast('/') + "/" + target)
                        val host = hostPath(binds, root.path, abs)
                        if (File(host).exists()) addBind(Bind(host, dest)) else Log.w(TAG, "symlink $dest -> $target: nothing there; left out")
                    }
                }
            }
        }
        val argv = request.getJSONArray("argv").let { a -> (0 until a.length()).map { a.getString(it) } }
        val env = LinkedHashMap<String, String>()
        request.optJSONObject("env")?.let { e -> e.keys().forEach { k -> env[k] = e.getString(k) } }

        require(argv.isNotEmpty())
        env.keys.removeAll { it.startsWith("DDNATV_") || it in setOf("LD_PRELOAD", "FLATPAK_BWRAP") }
        return Plan(root, binds, request.optString("cwd", "/").ifEmpty { "/" }, argv, env)
    }

    private val GLIBC_RELEASE = Regex("release version 2\\.(\\d+)")
    private val GLIBC_NEED = Regex("GLIBC_2\\.(\\d+)")
    private val glibcMinors = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private fun glibcMinor(file: File, pattern: Regex, pick: (Sequence<Int>) -> Int?): Int? {
        val key = "${file.path}:${file.length()}:${file.lastModified()}:${pattern.pattern}"
        glibcMinors[key]?.let { return it }
        val text = runCatching { String(file.readBytes(), Charsets.ISO_8859_1) }.getOrNull() ?: return null
        return pick(pattern.findAll(text).map { it.groupValues[1].toInt() })?.also { glibcMinors[key] = it }
    }

    internal fun normalize(path: String): String {
        val out = ArrayList<String>()
        for (part in path.split('/')) when (part) {
            "", "." -> {}
            ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
            else -> out.add(part)
        }
        return "/" + out.joinToString("/")
    }

    private fun inRoot(root: File, guest: String): File? {
        var f = root
        for (part in guest.split('/').filter { it.isNotEmpty() }) {
            if (part == "..") return null
            f = File(f, part)
            if (Files.isSymbolicLink(f.toPath())) return null
        }
        return f
    }

    private fun chmod(f: File, mode: Int) {
        try { Os.chmod(f.path, mode) } catch (e: Exception) {   }
    }

    private val SANDBOX_LOADERS = listOf("/usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1", "/usr/lib/ld-linux-aarch64.so.1",
        "/lib/ld-linux-aarch64.so.1", "/lib64/ld-linux-aarch64.so.1")
    private val SANDBOX_LIBCS = listOf("/usr/lib/aarch64-linux-gnu/libc.so.6", "/usr/lib/libc.so.6", "/lib/aarch64-linux-gnu/libc.so.6")
    private val SANDBOX_LIB_DIRS = listOf("/app/lib/aarch64-linux-gnu", "/app/lib", "/usr/lib/aarch64-linux-gnu", "/usr/lib")

    private fun nativeLaunch(original: Plan): Pair<List<String>, Map<String, String>> {
        val sandbox = original.root.path
        fun host(guest: String) = File(hostPath(original.binds, sandbox, guest))
        val hook = File(desktop, "usr/lib/libddnatv-hook.so")
        val ld = SANDBOX_LOADERS.map(::host).firstOrNull { it.isFile } ?: error("No ARM64 runtime loader")
        val libc = SANDBOX_LIBCS.map(::host).firstOrNull { it.isFile } ?: error("No ARM64 libc")
        val need = glibcMinor(hook, GLIBC_NEED) { it.maxOrNull() } ?: error("Unknown hook ABI")
        val have = glibcMinor(libc, GLIBC_RELEASE) { it.firstOrNull() } ?: error("Unknown runtime ABI")
        require(have >= need) { "Runtime glibc 2.$have is older than NativeGuest requires (2.$need)" }
        // Never patch OSTree objects or their hard-linked deployment in place.
        val compat = File(original.root.parentFile, "compat").apply { mkdir() }
        fun patched(file: File): File {
            val copy = file.copyTo(File(compat, file.name))
            ElfSeccompPatch.patchFile(copy)
            check(copy.setExecutable(true, true))
            return copy
        }
        val loader = patched(ld)
        val patchedLibc = patched(libc)
        // NativeGuest starts the loader again on exec, including env -> app.
        val plan = Plan(original.root, original.binds + listOf(
            Bind(loader.path, SANDBOX_LOADERS.first()),
            Bind(patchedLibc.path, SANDBOX_LIBCS.first()),
            Bind(compat.path, "/run/estoile-glibc")
        ), original.cwd, original.argv, original.env + ("LD_LIBRARY_PATH" to
            listOfNotNull("/run/estoile-glibc", original.env["LD_LIBRARY_PATH"]).joinToString(":")))
        val program = host(plan.envTool).canonicalFile
        require(program.isFile) { "No env in Flatpak runtime" }
        check(linkMounts(plan))
        writeRunpathConf(plan, ::host)
        val launch = envToolLaunch(loader, program, plan)
        val exec = File(context.applicationInfo.nativeLibraryDir, "libddexec.so")
        val env = linkedMapOf(
            "DDNATV_ROOT" to sandbox, "DDNATV_EXEC" to exec.path,
            "DDNATV_LINK_ROOT" to desktop.path, "DDNATV_REAL_EXE" to program.path,
            "DDNATV_BINDS" to plan.binds.joinToString("|") { "${it.host}:${it.guest}" },
            "DDNATV_USER" to "app", "DDNATV_HOSTNAME" to "estoile",
            "LD_LIBRARY_PATH" to (listOf(compat) + SANDBOX_LIB_DIRS.map(::host)).filter { it.isDirectory }.joinToString(":") { it.path },
            "LD_PRELOAD" to hook.path,
        )
        return (listOf(exec.path, loader.path) + launch) to env
    }

    internal fun envToolLaunch(loader: File, program: File, plan: Plan): List<String> =
        listOf(loader.path, "--argv0", File(plan.envTool).name, program.path, "-i") +
            plan.env.map { (k, v) -> "$k=$v" } + plan.argv

    private val runpathDirs = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    /**
     * ld.so opens a library's absolute RUNPATH (libpulse's pulseaudio/ directory) without the hook,
     * on Android's own filesystem, so those directories are listed for the hook in the sandbox's
     * ld.so.conf too, for each immutable checkout.
     */
    private fun writeRunpathConf(plan: Plan, host: (String) -> File) {
        val confDir = inRoot(plan.root, "/run/flatpak/ld.so.conf.d")?.takeIf { it.isDirectory } ?: return
        val dirs = sortedSetOf<String>()
        for (top in listOf("/usr/lib", "/app/lib")) {
            val real = host(top).takeIf { it.isDirectory }?.canonicalFile ?: continue
            dirs += runpathDirs.getOrPut(real.path) {
                real.walkTopDown().maxDepth(4).onEnter { !Files.isSymbolicLink(it.toPath()) }
                    .filter { it.isFile && ".so" in it.name && !Files.isSymbolicLink(it.toPath()) }
                    .flatMap { runCatching { ElfRunpath.read(it) }.getOrDefault(emptyList()) }
                    .filter { it.startsWith("/usr/") || it.startsWith("/app/") || it.startsWith("/lib") }
                    .distinct().toList()
            }
        }
        if (dirs.isEmpty()) return
        runCatching { File(confDir, "runtime-999-estoile-runpath.conf").writeText(dirs.joinToString("\n", postfix = "\n")) }
    }

    private fun linkMounts(plan: Plan): Boolean {
        val root = plan.root.toPath()
        plan.root.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }.map { it.toPath() }
            .filter { Files.isSymbolicLink(it) }.toList().forEach { link ->
                runCatching {
                    val target = Files.readSymbolicLink(link).toString()
                    if (!target.startsWith("/")) return@runCatching
                    Files.delete(link)
                    Files.createSymbolicLink(link, link.parent.relativize(root.resolve(target.removePrefix("/"))))
                }
            }
        // a mount inside another mount (a GL extension at /usr/lib/aarch64-linux-gnu/GL) needs its own
        // place: the links of the mounts it is in become directories of links to their entries
        val entryLinks = HashSet<java.nio.file.Path>()
        for (bind in plan.binds.sortedBy { it.guest.length }) {
            if (bind.guest == "/") continue
            val at = try {
                mountPlace(plan.root, bind.guest, entryLinks)?.also { at ->
                    val path = at.toPath()
                    if (path in entryLinks) {
                        Files.delete(path)
                        entryLinks.remove(path)
                    }
                }
            } catch (e: java.io.IOException) {
                Log.e(TAG, "native userland: could not make a place for ${bind.guest}", e)
                return false
            } ?: continue
            val path = at.toPath()
            if (at.exists() || Files.isSymbolicLink(path)) continue
            at.parentFile?.mkdirs()
            runCatching { Files.createSymbolicLink(path, java.nio.file.Paths.get(bind.host)) }
        }
        return true
    }

    private fun mountPlace(root: File, guest: String, entryLinks: MutableSet<java.nio.file.Path>): File? {
        val parts = guest.split('/').filter { it.isNotEmpty() }
        var f = root
        for ((i, part) in parts.withIndex()) {
            if (part == "..") return null
            f = File(f, part)
            val path = f.toPath()
            if (i == parts.lastIndex || !Files.isSymbolicLink(path)) continue
            val target = Files.readSymbolicLink(path)
            // a link of the sandbox's own tree, made relative above, is not a mount
            if (!target.isAbsolute) return null
            Files.delete(path)
            entryLinks.remove(path)
            Files.createDirectory(path)
            target.toFile().listFiles()?.forEach { entry ->
                val link = path.resolve(entry.name)
                Files.createSymbolicLink(link, entry.toPath())
                entryLinks.add(link)
            }
        }
        return f
    }


    private fun run(plan: Plan, client: LocalSocket, out: DataOutputStream) {
        val native = nativeLaunch(plan)
        val process = ProcessBuilder(native.first).redirectErrorStream(true)
            .directory(File(hostPath(plan.binds, plan.root.path, plan.cwd)).takeIf { it.isDirectory } ?: plan.root)
            .also { b -> b.environment().apply { clear(); putAll(native.second) } }.start()
        try {
            Thread({
                // On API 31 a reset during LocalSocket.read can abort the VM
                // in JNI. The request is complete, so only poll for shutdown.
                runCatching {
                    val watch = StructPollfd().apply {
                        fd = client.fileDescriptor
                        events = OsConstants.POLLIN.toShort()
                    }
                    while (!closed && process.isAlive && Os.poll(arrayOf(watch), 500) == 0) {
                        // Keep the wait bounded when a child exits before its peer.
                    }
                }
                if (process.isAlive) process.destroyForcibly()
            }, "flatpak-disconnect").start()
            frame(out, 'P', byteArrayOf())
            val buffer = ByteArray(16384)
            process.inputStream.use { stream ->
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    frame(out, 'O', buffer.copyOf(n))
                }
            }
            frame(out, 'X', process.waitFor().toString().toByteArray())
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor()
        }
    }

    private fun frame(out: DataOutputStream, kind: Char, payload: ByteArray) {
        out.writeByte(kind.code)
        out.writeInt(payload.size)
        out.write(payload)
        out.flush()
    }
}
