plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.nexus.os"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.nexus.os.preview"
        minSdk = 26
        targetSdk = 35
        versionCode = 23
        versionName = "0.15.4.1-forge-studio-lab"
    }
    buildFeatures { compose = true; aidl = false }
    sourceSets.getByName("main").java.srcDir(rootProject.file("ipc/src/main/java"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
}
