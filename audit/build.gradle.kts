plugins { id("com.android.application") }
android {
    namespace = "com.nexus.audit"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.nexus.audit"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.5.0-audit"
    }
    flavorDimensions += "access"
    productFlavors {
        create("unprivileged") {
            dimension = "access"
            applicationIdSuffix = ".unprivileged"
        }
        create("sameSigner") {
            dimension = "access"
            applicationIdSuffix = ".samesigner"
        }
    }
    buildFeatures { aidl = false }
    sourceSets.getByName("main").java.srcDir(rootProject.file("ipc/src/main/java"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
