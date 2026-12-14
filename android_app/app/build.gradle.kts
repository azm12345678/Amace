plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    buildFeatures { compose = true }

    signingConfigs {
        create("amace") {
            storeFile = file("amace-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildToolsVersion = "36.1.0"
    namespace = "io.am.ace.android"
    compileSdk = 36

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "io.am.ace.android"
        minSdk = 26
        targetSdk = 34
        versionCode = 10
        versionName = "1.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("amace")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
}

tasks.withType<org.gradle.api.tasks.compile.JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

dependencies {
    compileOnly(files("libs/libxposed-api-102.jar"))
    implementation(files("libs/service102.jar"))
    implementation(platform("androidx.compose:compose-bom:2024.04.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.1")
}

// AGP 9.3 runs a full release lint analysis on release (OOM: Metaspace on this SDK);
// the module is verified by hand on device, so skip the release lint tasks.
tasks.matching { it.name.startsWith("lintVital") }.configureEach { enabled = false }
