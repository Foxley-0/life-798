import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 敏感配置从 minimal/secrets.properties 读取，该文件不进版本控制。
// CI 由 workflow 从 GitHub Secrets 生成，本地开发自行创建。
val secretsFile = rootProject.file("secrets.properties")
val secrets = Properties().apply {
    if (secretsFile.exists()) secretsFile.inputStream().use { load(it) }
}

fun secret(key: String): String = secrets.getProperty(key, "")

android {
    namespace = "com.life798.mini"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.life798.mini"
        minSdk = 26
        targetSdk = 35
        // 2.4.0 —— 淋浴/洗衣进度改用系统原生实时通知，关水自动结算并给出本次用量费用。
        // versionCode 37 接在 2.3.0(36) 之后，保证从任何旧包都能直接覆盖安装。
        // 版本号只进不退：beta 用满 2.0.x 之后，正式版直接上 2.1.0。
        versionCode = 37
        versionName = "2.4.0"

        buildConfigField("String", "API_GATEWAY", "\"${secret("API_GATEWAY")}\"")
        buildConfigField("String", "APP_SIGN_SALT", "\"${secret("APP_SIGN_SALT")}\"")
        // 胖乖登录接口。不配也能编译：默认用实测地址，本地与 CI 都不需要额外 secret。
        buildConfigField(
            "String",
            "PANGGUAI_BASE",
            "\"${secret("PANGGUAI_BASE").ifBlank { "https://userapi.qiekj.com" }}\""
        )

        // 只发 64 位。目标环境是 arm64。
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    packaging {
        // 压缩 .so 打进 APK。minSdk 23 以后默认是「不压缩、直接 mmap」，
        // 这里开回老式打包，libwxqr.so 从 2.83 MB 压到 1.29 MB。
        jniLibs {
            useLegacyPackaging = true
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // 签名：CI 通过环境变量注入固定 keystore；本地缺省时回落到系统 debug 签名。
    // debug 与 release 共用同一签名，保证两个构建产物可以互相覆盖安装。
    val ksPath = System.getenv("ANDROID_KEYSTORE_PATH")
    val ksPass = System.getenv("ANDROID_KEYSTORE_PASSWORD")
    val ksAlias = System.getenv("ANDROID_KEY_ALIAS")
    val ksKeyPass = System.getenv("ANDROID_KEY_PASSWORD")
    val ksFile = ksPath?.takeIf { it.isNotBlank() }?.let { file(it) }
    val hasCustomSigning = ksFile != null && ksFile.exists() &&
        !ksPass.isNullOrBlank() && !ksAlias.isNullOrBlank() && !ksKeyPass.isNullOrBlank()

    signingConfigs {
        if (hasCustomSigning) {
            create("custom") {
                storeFile = ksFile
                storePassword = ksPass
                keyAlias = ksAlias
                keyPassword = ksKeyPass
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (hasCustomSigning) signingConfig = signingConfigs.getByName("custom")
        }

        getByName("release") {
            // 本地没有 keystore 密码时退回 debug 签名，这样 release 包能装到真机验证；
            // CI 有 Secrets，hasCustomSigning 为 true，仍然用正式签名
            signingConfig = if (hasCustomSigning) {
                signingConfigs.getByName("custom")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.17.0")
    // MIUI / HyperOS 风格组件库（取代 Material3）
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.4-rc01")
    // miuix-squircle 不在这里声明 —— miuix-ui 已经传递引入（squircleSurface 在用）
    implementation("top.yukonga.miuix.kmp:miuix-icons-android:0.9.4-rc01")
    // 设置项组件（ArrowPreference / OverlayDropdownPreference / SwitchPreference）
    implementation("top.yukonga.miuix.kmp:miuix-preference-android:0.9.4-rc01")
    // 背景流动效果依赖 RuntimeShader
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:0.9.4-rc01")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.0")

    // 扫码：用成熟封装库，避免自己处理帧旋转/裁剪/二值化
    // 纯 Java 实现，不依赖 Google Play 服务
    // CameraX：相机预览 + 图像分析两条独立管线
    implementation("androidx.camera:camera-core:1.6.2")
    implementation("androidx.camera:camera-camera2:1.6.2")
    implementation("androidx.camera:camera-lifecycle:1.6.2")
    implementation("androidx.camera:camera-view:1.6.2")
    // 扫码：微信二维码引擎（OpenCV WeChatQRCode 精简版），纯离线、不依赖 GMS。
    // so 在 src/main/jniLibs/arm64-v8a/libwxqr.so，模型在 assets/wxqr/。
    // 原来的 ML Kit（com.google.mlkit:barcode-scanning）已移除：
    // 它带的 libbarhopper_v3.so 单个就 4.72 MB，微信引擎含模型才 2.1 MB。

    // 支付宝 App 支付：服务端签好 prepayParam，客户端只负责唤起，不做二次签名。
    // 参考 Mercury000/HUEL-yktwx 的接法；依赖走 settings.gradle.kts 里的阿里云 public 镜像。
    implementation("com.alipay.sdk:alipaysdk-android:15.8.42")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    testImplementation("junit:junit:4.13.2")
}
