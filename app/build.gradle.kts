plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.localfm.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.localfm.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 77
        versionName = "1.15.3"
    }

    // Thông tin ký chỉ lấy từ biến môi trường (GitHub Secrets trong CI), không ghi trong repo.
    // Thiếu thông tin thì build local vẫn chạy bằng khoá debug mặc định của Android.
    val releaseStoreFile = System.getenv("SIGNING_STORE_FILE")
    val releaseStorePass = System.getenv("SIGNING_STORE_PASSWORD")
    val releaseKeyPass = System.getenv("SIGNING_KEY_PASSWORD")
    val hasReleaseKey = !releaseStoreFile.isNullOrBlank() &&
        !releaseStorePass.isNullOrBlank() &&
        !releaseKeyPass.isNullOrBlank() &&
        file(releaseStoreFile).exists()

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePass
                keyAlias = System.getenv("SIGNING_KEY_ALIAS") ?: "release"
                keyPassword = releaseKeyPass
            }
        }
    }

    buildTypes {
        debug {
            if (hasReleaseKey) signingConfig = signingConfigs.getByName("release")
        }
        release {
            isMinifyEnabled = false
            if (hasReleaseKey) signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // AGP 9.0+ built-in Kotlin: use compilerOptions instead of the removed kotlinOptions
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    // Theme.Material3 cho nền cửa sổ / dialog hệ thống
    implementation("com.google.android.material:material:1.12.0")
    // Bộ icon vector Material chính thức (đơn sắc) — không dùng emoji
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")

    // Máy chủ HTTP nhúng để chia sẻ file trong LAN
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    // Tạo mã QR cho địa chỉ Web Share
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("net.lingala.zip4j:zip4j:2.11.5")
    // Giải nén RAR (chỉ đọc)
    implementation("com.github.junrar:junrar:7.5.5")
    // Giải nén 7z (chỉ đọc) và bộ giải nén LZMA cho 7z
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
    // Lưu API key AI mã hoá
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    // Firebase: nhật ký chat (Firestore) và đăng nhập ẩn danh (Auth)
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    debugImplementation("androidx.compose.ui:ui-tooling")
}

// Chỉ áp dụng plugin Google Services khi có app/google-services.json (không có thì build vẫn chạy, chỉ tắt nhật ký Firebase)
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}
