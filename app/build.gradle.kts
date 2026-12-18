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
        versionCode = 2
        versionName = "0.2.0-dev"
        ndk { abiFilters += "arm64-v8a" }
    }
    packaging.jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols += "**/libddexec.so"
    }
    sourceSets["main"].apply {
        assets.directories.add("build/runtime/assets")
        assets.directories.add("build/base")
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
