import org.jetbrains.kotlin.gradle.dsl.JvmTarget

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
