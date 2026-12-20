plugins {
    id("com.android.application") version "9.0.1"
}

android {
    namespace = "org.celestia.estoile"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.celestia.estoile"
        minSdk = 28
        targetSdk = 36
        versionCode = 46
        versionName = "0.30.4"
        ndk { abiFilters += "arm64-v8a" }
    }
    packaging.jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols += "**/*.so"
    }
    sourceSets["debug"].apply {
        assets.directories.add("build/base")
        assets.directories.add("build/desktop")
        assets.directories.add("build/quick-manifest")
        assets.directories.add("build/graphics")
        assets.directories.add("build/runtime/assets")
    }
    sourceSets["release"].assets.directories.add("build/release-runtime")
    sourceSets["main"].apply {
        assets.directories.add("build/brand/assets")
        res.directories.add("build/brand/res")
        assets.directories.add("build/wayland/assets")
        jniLibs.directories.add("build/wayland/jniLibs")
        jniLibs.directories.add("build/runtime/jniLibs")
        jniLibs.directories.add("build/audio/jniLibs")
    }
}

val prepareRuntime by tasks.registering(Exec::class) {
    workingDir(rootDir)
    inputs.files(rootProject.fileTree("runtime"), rootProject.file("tools/runtime.sh"),
        rootProject.file("tools/pack.py"), rootProject.file("build/debian/packages.sha256"))
    outputs.dir(layout.buildDirectory.dir("runtime"))
    commandLine("bash", "tools/runtime.sh")
}
val prepareAudio by tasks.registering(Exec::class) {
    dependsOn(prepareRuntime)
    workingDir(rootDir)
    inputs.files(rootProject.file("tools/audio.sh"), rootProject.file("build/audio/pa.tar.gz"),
        rootProject.fileTree("DroidDeck/tools/aaudio-sink"), rootProject.fileTree("DroidDeck/tools/directaudio/sink"),
        rootProject.file("DroidDeck/app/src/main/assets/pulseaudio.tzst"),
        rootProject.fileTree("DroidDeck/app/src/main/jniLibs/arm64-v8a") { include("libpulse*.so", "libltdl.so", "libsndfile.so") })
    inputs.property("ndk", System.getenv("NDK") ?: "")
    if (System.getenv("NDK").isNullOrEmpty()) inputs.file(rootProject.file("build/audio/reference.apk"))
    outputs.dir(layout.buildDirectory.dir("audio"))
    commandLine("bash", "tools/audio.sh")
}
tasks.named("preBuild") { dependsOn(prepareAudio) }

val releaseRuntime by tasks.registering(Sync::class) {
    dependsOn(prepareRuntime)
    from(layout.buildDirectory.dir("runtime/assets")) {
        include("libddnatv-hook.so", "estoile-flatpak.so", "estoile-wps-net.so", "x11-launch")
    }
    into(layout.buildDirectory.dir("release-runtime"))
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(releaseRuntime) }

dependencies {
    "debugImplementation"(files("../build/termux/terminal-emulator.aar", "../build/termux/terminal-view.aar"))
}

val prepareBase by tasks.registering(Exec::class) {
    workingDir(rootDir)
    inputs.files(rootProject.file("tools/base.py"), rootProject.file("tools/base.sha256"),
        rootProject.fileTree("build/trixie-oci"), rootProject.file("build/ca-certificates.deb"),
        rootProject.fileTree("build/termux") { include("*.aar") })
    outputs.dir(layout.buildDirectory.dir("base"))
    commandLine("python3", "tools/base.py")
}
tasks.matching { it.name == "preDebugBuild" }.configureEach { dependsOn(prepareBase) }

val prepareGpu by tasks.registering(Exec::class) {
    dependsOn(prepareRuntime)
    workingDir(rootDir)
    inputs.files(rootProject.fileTree("graphics"), rootProject.file("tools/gpu.sh"),
        rootProject.file("tools/prepare-zink.sh"), rootProject.file("tools/zink.sh"),
        rootProject.file("desktop/pen.lock"), rootProject.file("tools/prepare-kwin.sh"),
        rootProject.fileTree("compositor"), rootProject.file("tools/wayland.sh"), fileTree("src/main/jniLibs"),
        rootProject.file("tools/prepare-gpu.sh"), rootProject.file("tools/runtime.sh"),
        rootProject.file("build/debian/packages.sha256"))
    outputs.dir(layout.buildDirectory.dir("graphics"))
    outputs.dir(layout.buildDirectory.dir("wayland"))
    commandLine("bash", "tools/gpu.sh")
}
tasks.named("preBuild") { dependsOn(prepareGpu) }

val prepareKWin by tasks.registering(Exec::class) {
    dependsOn(prepareGpu, prepareBase)
    workingDir(rootDir)
    inputs.files(rootProject.fileTree("desktop") { exclude("plasma*.lock", "apps68.lock", "m4-*") }, rootProject.file("tools/kwin.py"),
        rootProject.file("tools/prepare-kwin.sh"), layout.buildDirectory.dir("base"),
        layout.buildDirectory.dir("graphics"))
    outputs.dir(layout.buildDirectory.dir("desktop"))
    commandLine("bash", "-c", "tools/prepare-kwin.sh && python3 tools/kwin.py")
}
tasks.matching { it.name == "preDebugBuild" }.configureEach { dependsOn(prepareKWin) }

val prepareQuick by tasks.registering(Exec::class) {
    dependsOn(prepareKWin)
    workingDir(rootDir)
    inputs.files(rootProject.file("tools/quick.py"), rootProject.file("tools/prepare-kwin.sh"),
        rootProject.file("desktop/quick.lock"), rootProject.file("desktop/Sky.qml"),
        layout.buildDirectory.dir("desktop"), layout.buildDirectory.dir("graphics"),
        layout.buildDirectory.dir("base"))
    outputs.dir(layout.buildDirectory.dir("quick-manifest"))
    outputs.file(layout.buildDirectory.file("images/quick.zip"))
    commandLine("python3", "tools/quick.py")
}
tasks.matching { it.name == "preDebugBuild" }.configureEach { dependsOn(prepareQuick) }

val prepareBrand by tasks.registering(Sync::class) {
    val design = rootProject.file("Estoile-Design")
    into(layout.buildDirectory.dir("brand"))
    from(design.resolve("distro_icon/estoile-fastfetch.txt")) { into("assets/plasma") }
    for ((path, name) in mapOf(
        "app_icon/png/celestia-estoile-512.png" to "avatar.png",
        "ref/estoile-ori.png" to "orbit.png",
        "ref/estoile-rotated-45.png" to "user_orbit.png",
        "Interstellar_Gura.jpeg" to "interstellar.jpg"
    )) {
        from(design.resolve(path)) {
            into("res/drawable-nodpi")
            rename { name }
        }
    }
}
tasks.named("preBuild") { dependsOn(prepareBrand) }
