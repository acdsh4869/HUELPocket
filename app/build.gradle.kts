import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

// ── 签名 ───────────────────────────────────────────────────────────────
// 口袋财大自己的 release keystore（与上游 ZZUPocket 签名脱钩）。
// 凭据在仓库根的 keystore.properties（已 gitignore），keystore 文件本身在仓库之外，
// 由用户本人保管；缺失时 release 构建**直接失败**而不是静默退回 debug 签名。
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
val releaseStoreFile = keystoreProps.getProperty("storeFile")?.let { file(it) }
val hasReleaseSigning = releaseStoreFile?.exists() == true

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.huelpocket.app"

    // Lint baseline：只吸收本次任务之前就存在的历史问题（focus/schedule 等模块），
    // 新增代码的 lint 问题仍会照常报错，不被 baseline 掩盖。
    lint {
        baseline = file("lint-baseline.xml")
        abortOnError = true
    }

    compileSdk = 36

    defaultConfig {
        applicationId = "com.huelpocket.app"
        minSdk = 31
        targetSdk = 36
        versionCode = 107
        // 版本号从 0.1.0 重新起算（fork 残留的 0.33.x 与上游脱钩）；
        // ⚠️ 升级判断只认 versionCode（Android 的规则），versionName 是给人看的；
        // 每次发版 versionCode 必须 +1。versionCode 归零后旧包（97+）无法覆盖安装，需卸载重装。
        versionName = "0.18.9"

        // 瘦身：本应用无 JNI 业务代码，minSdk = 31（Android 12+ 全是 64 位设备），
        // 只打 arm64-v8a 一份 so，直接省掉约一半的第三方 native 体积；中文资源全量保留。
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        resourceConfigurations += listOf("zh")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("huelpocket") {
                storeFile = releaseStoreFile
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // debug 包用 debug 签名（内测真机分发走 debug 包，不走 release 签名）
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("huelpocket")
            }
        }
        // 日常真机自测用的 R8 包：压缩/混淆口径与 release 完全一致。
        //
        // 签名策略：本机存在 keystore.properties 时**复用正式 huelpocket 签名** ——
        // 否则自测包与 GitHub 正式包签名不一致，`adb install -r` 会因签名冲突被系统拒绝，
        // 只能卸载重装（清数据、重新登录）。无私钥环境（CI / 他人机器）再回退 debug 签名，
        // 保证这条构建链路在任何机器上都能跑通。
        create("staging") {
            initWith(getByName("release"))
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("huelpocket")
            } else {
                signingConfigs.getByName("debug")
            }
            matchingFallbacks += listOf("release", "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/DEPENDENCIES",
            "/META-INF/LICENSE*",
            "/META-INF/NOTICE*",
            "/META-INF/*.version",
            "DebugProbesKt.bin",
            "kotlin-tooling-metadata.json",
            "**/*.proto",
        )
        // 独立 APK 分发（GitHub / 蓝奏云）：压缩 dex 与 so 显著减小安装包体积；
        // 安装时由系统解压 so / ART 结合 baseline.prof 编译，不增加运行时内存占用。
        jniLibs {
            useLegacyPackaging = true
        }
        dex {
            useLegacyPackaging = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Compose 编译器报告：输出 unstable 类与不可跳过 composable 清单到 build/compose_compiler/。
// OptimizeNonSkippingGroups 裁剪无需跳过的重组分组字节码，减小 DEX 并降低组合开销。
composeCompiler {
    reportsDestination = layout.buildDirectory.dir("compose_compiler")
    metricsDestination = layout.buildDirectory.dir("compose_compiler")
    featureFlags.add(org.jetbrains.kotlin.compose.compiler.gradle.ComposeFeatureFlag.OptimizeNonSkippingGroups)
}

// Room 导出 schema，便于日后写迁移。ksp{} 是项目级扩展，必须放在 android{} 之外。
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// 仅在真正执行 Release 打包/签名相关任务时校验 keystore.properties，
// 保证无私钥环境仍可正常跑 Debug 构建与单元测试，同时禁止 Release 静默退回 debug 签名。
gradle.taskGraph.whenReady {
    val needsReleaseSigning = allTasks.any { task ->
        task.project == project &&
            task.name.contains("Release", ignoreCase = true) &&
            (task.name.startsWith("assemble") ||
                task.name.startsWith("bundle") ||
                task.name.startsWith("package") ||
                task.name.startsWith("sign") ||
                task.name.startsWith("install"))
    }
    if (needsReleaseSigning && !hasReleaseSigning) {
        throw GradleException(
            "release 构建缺少签名：请在仓库根创建 keystore.properties " +
                "（storeFile/storePassword/keyAlias/keyPassword），keystore 由用户本人保管。",
        )
    }
}

dependencies {
    implementation(project(":glass-ui"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Material You 配色生成（由种子色算出整套 M3 浅/深配色，见 ui/theme/MaterialYouScheme.kt）
    implementation(libs.material.color.utilities)

    // 网络（不用 Retrofit：接口少，且 CAS 登录的 POST 走 query string，裸 OkHttp 更直接）
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    // 本地存储
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)

    // 图书馆 / 胖乖扫码：CameraX 取流 + 纯离线轻量 ZXing QR 解码（零 native .so、零 GMS 依赖）
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)

    // 番茄钟随机提示音：以前台媒体播放为发声主链路（见 focus/FocusMediaService.kt）
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
