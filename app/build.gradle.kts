import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 签名凭据不写入版本库：优先读环境变量，其次读本机 keystore.properties
val signingProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun signingSecret(envName: String, propName: String): String? {
    System.getenv(envName)?.takeIf { it.isNotBlank() }?.let { return it }
    signingProps.getProperty(propName)?.takeIf { it.isNotBlank() }?.let { return it }
    return null
}

val releaseStorePath = signingSecret("SCS_KEYSTORE", "storeFile")
    ?: "/storage/emulated/0/Download/SteamCardSeller/keystore/steamcardseller-release.jks"

android {
    namespace = "com.yuusongs.steamcardseller"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.yuusongs.steamcardseller"
        // 最低 Android 10：更低版本写公共下载目录需要存储权限，
        // 会在首次导出时弹出授权窗口，与本应用「不申请存储权限」的设计冲突。
        // 提高门槛后旧设备直接无法安装，也就不存在权限弹窗的问题。
        minSdk = 29
        targetSdk = 34
        versionCode = 9
        versionName = "1.0.6-beta 3"
    }

    signingConfigs {
        create("release") {
            val store = File(releaseStorePath)
            if (store.exists()) {
                storeFile = store
                storePassword = signingSecret("SCS_STORE_PASSWORD", "storePassword")
                keyAlias = signingSecret("SCS_KEY_ALIAS", "keyAlias") ?: "steamcardseller"
                keyPassword = signingSecret("SCS_KEY_PASSWORD", "keyPassword")
                    ?: signingSecret("SCS_STORE_PASSWORD", "storePassword")
                // v1 兼容 Android 7 以下，v2 为 Android 7+ 必需，v3 支持未来密钥轮替
                isV1SigningEnabled = true
                isV2SigningEnabled = true
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    // minSdk 提到 29 后，AGP 会把 dex 以「未压缩」方式打进 APK（安装时按需解压），
    // 安装包因此从 6 MB 涨到 13 MB。这里强制沿用传统压缩方式，
    // 换取更小的下载体积；安装耗时略有增加，但差别对用户几乎无感。
    packaging {
        dex {
            useLegacyPackaging = true
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("io.coil-kt:coil:2.6.0")
    implementation("com.google.zxing:core:3.5.3")
}
