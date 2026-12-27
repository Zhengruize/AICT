import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest

plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_22
    targetCompatibility = JavaVersion.VERSION_22
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_22)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform-linux"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    // GTK4 / libadwaita / WebKitGTK 的 Java-GI 绑定（用户确认引入 gtk + adw + webkit）
    implementation("io.github.jwharm.javagi:gtk:0.12.2")
    implementation("io.github.jwharm.javagi:adw:0.12.2")
    implementation("io.github.jwharm.javagi:webkit:0.12.2")

    testImplementation("junit:junit:4.13.2")
}

application {
    mainClass.set("com.aichat.terminal.gtk.MainKt")
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

// ---------------- Linux 打包：jlink 运行时 + 便携 tar.gz + .deb ----------------

val appVersion = "6.0.0"
val packagingDir = rootProject.file("packaging")
val distStageDir = layout.buildDirectory.dir("linux-dist/aict-linux-$appVersion")
val jlinkRuntimeDir = layout.buildDirectory.dir("jlink-runtime")
val debArch = if (System.getProperty("os.arch").contains("aarch64")) "arm64" else "amd64"

tasks.register<Exec>("jlinkRuntime") {
    dependsOn("installDist")
    val out = jlinkRuntimeDir.get().asFile
    val javaHome = System.getProperty("java.home")
    doFirst {
        if (out.exists()) out.deleteRecursively()
    }
    commandLine(
        "$javaHome/bin/jlink",
        "--add-modules", "java.se,jdk.unsupported,jdk.httpserver,jdk.crypto.ec,jdk.zipfs,jdk.localedata",
        "--strip-debug",
        "--no-header-files",
        "--no-man-pages",
        "--compress=zip-6",
        "--output", out.absolutePath,
    )
}

val stageDist = tasks.register<Sync>("stageDist") {
    dependsOn("installDist", "jlinkRuntime")
    into(distStageDir)
    from(layout.buildDirectory.dir("install/app-gtk/lib")) { into("lib/app") }
    from(jlinkRuntimeDir) { into("lib/runtime") }
    from(File(packagingDir, "launch.sh")) {
        into("bin")
        rename { "aict" }
    }
    from(File(packagingDir, "aict.desktop")) { into("share/applications") }
    from(File(packagingDir, "aict.svg")) { into("share/icons/hicolor/scalable/apps") }
    from(rootProject.file("../LICENSE")) { into("share/doc/aict") }
    doLast {
        File(distStageDir.get().asFile, "bin/aict").setExecutable(true, false)
    }
}

tasks.register<Exec>("packageTar") {
    dependsOn(stageDist)
    val outDir = layout.buildDirectory.dir("dist").get().asFile
    val outFile = File(outDir, "aict-linux-$appVersion.tar.gz")
    inputs.dir(distStageDir)
    inputs.file(File(packagingDir, "launch.sh"))
    doFirst {
        outDir.mkdirs()
        if (outFile.exists()) outFile.delete()
    }
    workingDir(distStageDir.get().asFile.parentFile)
    commandLine("tar", "-czf", outFile.absolutePath, distStageDir.get().asFile.name)
    outputs.file(outFile)
}

tasks.register<Exec>("packageDeb") {
    dependsOn(stageDist)
    val outDeb = layout.buildDirectory.file("dist/aict_${appVersion}_$debArch.deb").get().asFile
    inputs.dir(distStageDir)
    inputs.file(File(packagingDir, "build-deb.sh"))
    commandLine(
        "sh",
        File(packagingDir, "build-deb.sh").absolutePath,
        distStageDir.get().asFile.absolutePath,
        appVersion,
        outDeb.absolutePath,
    )
    doFirst { outDeb.parentFile.mkdirs() }
    outputs.file(outDeb)
}

tasks.register("packageChecksums") {
    dependsOn("packageTar", "packageDeb")
    val distDir = layout.buildDirectory.dir("dist").get().asFile
    val out = File(distDir, "SHA256SUMS")
    val artifacts = listOf(
        File(distDir, "aict_${appVersion}_$debArch.deb"),
        File(distDir, "aict-linux-$appVersion.tar.gz"),
    )
    doLast {
        val md = MessageDigest.getInstance("SHA-256")
        val lines = artifacts.map { f ->
            val digest = md.digest(f.readBytes()).joinToString("") { "%02x".format(it) }
            "$digest  ${f.name}"
        }
        out.writeText(lines.joinToString("\n") + "\n")
    }
    inputs.files(artifacts)
    outputs.file(out)
}

tasks.register("packageLinux") {
    group = "distribution"
    description = "构建 Linux 发布包（便携 tar.gz + .deb + SHA256SUMS，内含 jlink 运行时）"
    dependsOn("packageTar", "packageDeb", "packageChecksums")
}
