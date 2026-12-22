plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "it.example.tessera"
    compileSdk = 35
    defaultConfig {
        applicationId = "it.example.tessera"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        resources { excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF" }
    }
}
dependencies {
    implementation("org.jmrtd:jmrtd:0.8.3")
    implementation("net.sf.scuba:scuba-sc-android:0.0.26")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
}
