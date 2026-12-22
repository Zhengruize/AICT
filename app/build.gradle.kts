import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.aichat.terminal"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.aichat.terminal"
        minSdk = 26
        targetSdk = 36
        versionCode = 18
        versionName = "4.3.0"
    }

    // 发布签名所需的密钥与密码不进入仓库：把 keystore 放到 keystore/aichat-terminal.jks，
    // 并通过环境变量 AICHAT_KEYSTORE_PASSWORD、AICHAT_KEY_ALIAS、AICHAT_KEY_PASSWORD 提供。
    // 未配置 keystore 或密码时，release 构建自动回退到 debug 签名。
    val releaseKeystore = rootProject.file("keystore/aichat-terminal.jks")
    val releaseStorePassword = System.getenv("AICHAT_KEYSTORE_PASSWORD")
    val hasReleaseSigning = releaseKeystore.exists() && !releaseStorePassword.isNullOrBlank()
    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = releaseKeystore
                storePassword = releaseStorePassword
                keyAlias = System.getenv("AICHAT_KEY_ALIAS") ?: "aichat"
                keyPassword = System.getenv("AICHAT_KEY_PASSWORD") ?: releaseStorePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/INDEX.LIST"
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // 测试提速：每个测试类仍需独立 JVM —— Compose/Robolectric 测试类共享 JVM 时，
            // Dispatchers.Main 的 Handler 会绑定到前一个测试的 Looper，后续 Activity 的
            // viewModelScope 协程永远得不到调度（界面一直停在 Loading，waitUntil 10 秒超时）。
            // 因此保留 forkEvery=1，但把测试类并行到多个 worker，把 5-10 分钟压到 2 分钟左右。
            all { test ->
                test.forkEvery = 1
                test.maxParallelForks = 2
                test.maxHeapSize = "768m"
                test.jvmArgs("-XX:MaxMetaspaceSize=512m")
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// 第三方 LaTeX 渲染库以 Java 21 字节码发布；单元测试在 JVM 21 上运行（Android 端仍编译为 Java 17 目标）
tasks.withType<Test>().configureEach {
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // 数学公式渲染（纯 Kotlin/Compose，内置 KaTeX 字体与度量）
    implementation("io.github.huarangmeng:latex-renderer:1.9.0")
    implementation("io.github.huarangmeng:latex-fonts-katex:1.9.0")
    // SVG 离屏渲染（draw-svg / draw-chart / draw-flow 与 view-assets 共用）
    implementation("com.caverock:androidsvg-aar:1.4")
    // run_js 工具：Rhino JavaScript 引擎（解释模式，无 JVM 字节码生成，兼容 Android）
    implementation("org.mozilla:rhino:1.7.15.1")
    implementation(project(":plugin-sdk"))

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation(composeBom)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
}
