plugins { id("com.android.application") }
android {
    namespace = "com.nexus.runtime"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.nexus.runtime"
        minSdk = 26
        targetSdk = 35
        versionCode = 7
        versionName = "0.6.2-terminal-lab"
    }
    buildFeatures { aidl = false }
    sourceSets.getByName("main").java.srcDir(rootProject.file("ipc/src/main/java"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
