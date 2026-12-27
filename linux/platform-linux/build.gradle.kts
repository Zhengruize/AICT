import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    // SVG → PNG 渲染（用户选定 Apache Batik）
    implementation("org.apache.xmlgraphics:batik-transcoder:1.20")
    implementation("org.apache.xmlgraphics:batik-codec:1.20")

    // 媒体处理（用户选定 JavaCV/FFmpeg，仅引入 Linux x86_64/arm64 原生包）
    implementation("org.bytedeco:javacv:1.5.14") { isTransitive = false }
    implementation("org.bytedeco:javacpp:1.5.14")
    implementation("org.bytedeco:javacpp:1.5.14:linux-x86_64")
    implementation("org.bytedeco:javacpp:1.5.14:linux-arm64")
    implementation("org.bytedeco:ffmpeg:8.1.2-1.5.14")
    implementation("org.bytedeco:ffmpeg:8.1.2-1.5.14:linux-x86_64")
    implementation("org.bytedeco:ffmpeg:8.1.2-1.5.14:linux-arm64")

    testImplementation("junit:junit:4.13.2")
}
