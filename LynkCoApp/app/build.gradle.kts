import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 从仓库根目录 secrets.properties 读取签名密钥（该文件被 .gitignore 忽略，不会上传）。
// 缺失时用空字符串占位，App 可编译，但对应签名在运行时不可用。
val signingSecrets = Properties().apply {
    val f = rootProject.file("../secrets.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun secretOf(key: String): String = (signingSecrets.getProperty(key) ?: "")
    .replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "com.lynkco.diy"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lynkco.diy"
        minSdk = 26
        targetSdk = 35
        versionCode = 17
        versionName = "0.13.2"

        // 签名密钥由本地 secrets.properties 提供，不从源码硬编码
        buildConfigField("String", "GRIC_APP_SECRET", "\"${secretOf("GRIC_APP_SECRET")}\"")
        buildConfigField("String", "GRIC_AES_KEY", "\"${secretOf("GRIC_AES_KEY")}\"")
        buildConfigField("String", "GRIC_AES_IV", "\"${secretOf("GRIC_AES_IV")}\"")
        buildConfigField("String", "UAA_H5_SECRET", "\"${secretOf("UAA_H5_SECRET")}\"")
        buildConfigField("String", "UAA_NATIVE_SECRET", "\"${secretOf("UAA_NATIVE_SECRET")}\"")
        buildConfigField("String", "UAA_APP_SIGNATURE", "\"${secretOf("UAA_APP_SIGNATURE")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
