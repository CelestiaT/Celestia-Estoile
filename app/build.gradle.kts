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
        versionCode = 41
        versionName = "0.28.0-preview"
        ndk { abiFilters += "arm64-v8a" }
    }
    packaging.jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols += "**/*.so"
    }
    sourceSets["main"].apply {
        assets.directories.add("build/runtime/assets")
        assets.directories.add("build/base")
        assets.directories.add("build/desktop")
        assets.directories.add("build/quick-manifest")
        assets.directories.add("build/brand/assets")
        res.directories.add("build/brand/res")
        assets.directories.add("build/graphics")
        assets.directories.add("build/wayland/assets")
        jniLibs.directories.add("build/wayland/jniLibs")
        jniLibs.directories.add("build/runtime/jniLibs")
    }
}

val prepareRuntime by tasks.registering(Exec::class) {
    workingDir(rootDir)
    inputs.files(rootProject.fileTree("runtime"), rootProject.file("tools/runtime.sh"),
        rootProject.file("tools/pack.py"), rootProject.file("build/debian/packages.sha256"))
    outputs.dir(layout.buildDirectory.dir("runtime"))
    commandLine("bash", "tools/runtime.sh")
}
tasks.named("preBuild") { dependsOn(prepareRuntime) }

dependencies {
    implementation(files("../build/termux/terminal-emulator.aar", "../build/termux/terminal-view.aar"))
}

val prepareBase by tasks.registering(Exec::class) {
    workingDir(rootDir)
    inputs.files(rootProject.file("tools/base.py"), rootProject.file("tools/base.sha256"),
        rootProject.fileTree("build/trixie-oci"), rootProject.file("build/ca-certificates.deb"),
        rootProject.fileTree("build/termux") { include("*.aar") })
    outputs.dir(layout.buildDirectory.dir("base"))
    commandLine("python3", "tools/base.py")
}
tasks.named("preBuild") { dependsOn(prepareBase) }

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
tasks.named("preBuild") { dependsOn(prepareKWin) }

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
tasks.named("preBuild") { dependsOn(prepareQuick) }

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
