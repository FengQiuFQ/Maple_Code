import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val releaseStoreFile = System.getenv("MAPLE_RELEASE_STORE_FILE")?.takeIf { it.isNotBlank() }
    ?: System.getenv("ETA_RELEASE_STORE_FILE")
val releaseStorePassword = System.getenv("MAPLE_RELEASE_STORE_PASSWORD")?.takeIf { it.isNotBlank() }
    ?: System.getenv("ETA_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = System.getenv("MAPLE_RELEASE_KEY_ALIAS")?.takeIf { it.isNotBlank() }
    ?: System.getenv("ETA_RELEASE_KEY_ALIAS")
val releaseKeyPassword = System.getenv("MAPLE_RELEASE_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
    ?: System.getenv("ETA_RELEASE_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }

val t3LocalProperties = Properties().apply {
    rootProject.file("t3.local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
val t3AppKey = providers.environmentVariable("MAPLE_T3_APP_KEY").orNull
    ?.takeIf { it.isNotBlank() }
    ?: t3LocalProperties.getProperty("MAPLE_T3_APP_KEY", "")

// 社区库（提示词库与 Skill 库）的 GitHub OAuth App Client ID，需开启 Device Flow；为空时应用内显示未配置。
val mapleLocalProperties = Properties().apply {
    rootProject.file("maple.local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
val githubClientId = (
    providers.environmentVariable("MAPLE_GITHUB_CLIENT_ID").orNull?.takeIf { it.isNotBlank() }
        ?: mapleLocalProperties.getProperty("MAPLE_GITHUB_CLIENT_ID", "")
    ).filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

// CI 默认传入提交号，按 SemVer 构建元数据追加为 +<sha>；发版与手动纯版本打包不传
val buildMetadata = providers.gradleProperty("eta.buildMetadata").orNull?.takeIf { it.isNotBlank() }
require(buildMetadata == null || buildMetadata.matches(Regex("[0-9A-Za-z.-]+"))) {
    "eta.buildMetadata 只能包含字母、数字、点和连字符"
}
val buildMetadataSuffix = buildMetadata?.let { "+$it" }.orEmpty()

android {
    namespace = "io.github.mangi.eta"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        // 包名独立于源码命名空间：命名空间保持 Eta 的源码目录结构，安装身份属于 Maple_Code。
        applicationId = "dev.mapleai.code"
        minSdk = 33
        targetSdk = 37
        // versionCode 规则：yyyyMMdd + 两位当日序号（01 起），发版时随 versionName 一起手动递增。
        versionCode = 2026122503
        versionName = "3.1.5"
        buildConfigField("String", "T3_APP_KEY", "\"${t3AppKey.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "GITHUB_CLIENT_ID", "\"$githubClientId\"")

        ndk {
            // 同时过滤本地与依赖 AAR 的原生库，确保 APK 仅包含 ARM64。
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(requireNotNull(releaseStoreFile))
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            // 版本名带构建类型标记，设置页与 APK 文件名据此区分 Debug 包
            versionNameSuffix = "-debug" + buildMetadataSuffix
            isMinifyEnabled = false
            isPseudoLocalesEnabled = true
        }
        release {
            versionNameSuffix = buildMetadataSuffix
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    androidResources {
        localeFilters += listOf("en", "b+zh+Hans", "b+zh+Hant")
    }

    packaging {
        dex {
            useLegacyPackaging = true
        }
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += setOf("**/libproot_exec.so", "**/libproot_loader.so", "**/libeta_pty.so")
            keepDebugSymbols += "**/libartseek_exec.so"
        }
        resources {
            // 合并 Xposed 模块声明，避免 release 裁剪后模块入口失效
            merges += "META-INF/xposed/*"
            // 仅排除会引发打包冲突的签名/版本元数据，避免误伤 Compose 资源
            excludes += "META-INF/*.kotlin_module"
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/io.netty.versions.properties"
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
        // versionCode 采用日期编码，已发布值只能递增；上限 2100000000 足够覆盖到 2099 年。
        disable += "HighAppVersionCode"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric 在高版本 JDK 下需要访问内部 API，参数只作用于测试 JVM。
        unitTests.all {
            // Thousands of Robolectric cases otherwise accumulate in the default 512 MB worker.
            it.maxHeapSize = "2g"
            it.maxParallelForks = 1
            it.forkEvery = 50
            it.testLogging.events("started", "failed", "skipped")
            it.jvmArgs(
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.security=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
                "--enable-native-access=ALL-UNNAMED",
            )
            // 截图测试的输出目录：只有显式传入 -Pmaple.screenshots.dir 时才出图，平时跳过。
            providers.gradleProperty("maple.screenshots.dir").orNull?.let { dir ->
                it.systemProperty("maple.screenshots.dir", dir)
            }
        }
    }
}

androidComponents {
    onVariants { variant ->
        // 文件名只取 versionName：构建类型标记与 CI 构建元数据都由 versionNameSuffix 带出
        variant.outputs.forEach { output ->
            output.outputFileName.set(output.versionName.map { "MapleCode-v$it.apk" })
        }
    }
}

tasks.configureEach {
    if (name == "preReleaseBuild") {
        doFirst { require(t3AppKey.isNotBlank()) { "MAPLE_T3_APP_KEY is required for Release builds" } }
    }
}

dependencies {
    implementation(files(
        "libs/Android_CN_OAID-4.2.17.aar",
        "libs/ads-identifier-huawei-3.4.62.300.aar",
        "libs/ads-identifier-honor-1.0.2.301.aar",
    ))
    coreLibraryDesugaring(libs.desugar.jdk.libs.nio)
    implementation(libs.jsoup)
    implementation(libs.commons.compress)
    implementation(libs.xz)
    compileOnly(libs.libxposed.api)
    // UI 侧 RemotePreferences 写入桥：通过 XposedService 将配置提交到 LSPosed 数据库；
    // Hook 侧用 XposedInterface.getRemotePreferences 读取当前进程持有的配置缓存。
    implementation(libs.libxposed.service)
    implementation(libs.dexkit)
    constraints {
        // 锁定窗口尺寸与 AndroidX 核心组件版本，避免依赖传递版本漂移。
        implementation(libs.androidx.compose.window.size)
        implementation(libs.androidx.core.ktx)
    }
    implementation(libs.miuix.ui)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.icons.symbol)
    implementation(libs.miuix.material)
    implementation(libs.miuix.nav)
    implementation(libs.miuix.preference)
    implementation(libs.material.icons.extended)
    implementation(libs.androidx.navigationevent)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.activity.compose)
    implementation(libs.webkit)
    // 只使用 GFM 解析器；聊天渲染层由 ui/markdown 自建，按块冻结并接入逐字显现。
    implementation(libs.intellij.markdown)
    implementation(libs.ratex.android)
    implementation(libs.hidden.api.bypass)
    // Shizuku / Sui（Apache-2.0）：手机操控的连接方式之一，android_shell 与后台虚拟屏可用它代替 Root。
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    // DataStore：Provider / Model 结构化 JSON 与当前选中 ID 等键值
    implementation(libs.datastore.preferences)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // OkHttp：替代 HttpURLConnection，支持 SSE
    implementation(libs.okhttp)
    implementation(libs.nimbus.jose.jwt)
    implementation(libs.okhttp.sse)
    implementation(libs.bouncycastle.bcprov)
    implementation(libs.zxing.core)
    implementation(libs.android.svg)

    // Kotlinx Serialization：Provider 设置与运行时配置 JSON
    implementation(libs.kotlinx.serialization.json)

    // Coroutines：显式引入，避免依赖传递版本不确定
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.room.testing)
    testImplementation(libs.robolectric)
}
