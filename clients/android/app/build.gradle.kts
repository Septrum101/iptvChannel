plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.septrum101.iptv"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.septrum101.iptv"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    // Phone and TV ship as separate APKs cut from one code base: what both share
    // lives in src/main, each flavor adds only its own entry activity and
    // interaction layer (src/phone, src/tv). Both keep the applicationId from
    // defaultConfig, so either APK upgrades an existing install in place and the
    // stored pairing survives.
    flavorDimensions += "device"
    productFlavors {
        create("phone") { dimension = "device" }
        create("tv") { dimension = "device" }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // For debugging on emulators: debug builds force CheckJNI, which deadlocks or SEGVs on an
            // API 30 emulator under media3's high-rate JNI array copies. Release builds are fine and are
            // signed with the debug key so they install as easily.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":core"))

    val composeBom = platform("androidx.compose:compose-bom:2024.10.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.navigation:navigation-compose:2.8.2")
    implementation("androidx.core:core-ktx:1.13.1")
}
