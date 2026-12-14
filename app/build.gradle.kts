plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "tbn.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        // The Kotlin namespace stays tbn.*; only the installed id changes.
        applicationId = "dev.Scharkenberg.TB"
        minSdk = 24
        targetSdk = 37
        versionCode = 500
        versionName = "0.5.0"
    }

    buildTypes {
        release {
            optimization { enable = true }
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += listOf("/META-INF/**/LICENSE.txt", "/kotlin/**.kotlin_builtins", "DebugProbesKt.bin", "/META-INF/*.version")
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":site"))
    implementation(project(":design"))
    implementation(project(":feature:members"))
    implementation(project(":feature:profile"))
    implementation(project(":feature:chat"))
    implementation(project(":feature:map"))
    implementation(project(":feature:videos"))
    implementation(project(":feature:account"))
    implementation(libs.coil.okhttp)
    implementation(libs.maplibre)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.okhttp)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.work)
    implementation(libs.room.runtime)
    implementation(libs.core.ktx)
}

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose_stability.conf"))
}
