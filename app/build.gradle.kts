import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val local = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.prochainpassage"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.prochainpassage"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        // Personal builds only: a key inside an APK can be extracted. Before a public release,
        // point PRIM_BASE_URL at a caching proxy and keep the key on that server.
        buildConfigField("String", "PRIM_API_KEY", "\"${local.getProperty("PRIM_API_KEY", "").trim()}\"")
        buildConfigField("String", "PRIM_BASE_URL", "\"https://prim.iledefrance-mobilites.fr/marketplace\"")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
