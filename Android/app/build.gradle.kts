plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "tbn.app"
    buildToolsVersion = "37.0.0"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "dev.Scharkenberg.TB"
        minSdk = 24
        targetSdk = 37
        // 0.5.6, written 000506.
        versionCode = 506
        versionName = "0.5.6"
    }

    buildTypes {
        release {
            optimization { enable = true }
            signingConfig = signingConfigs.getByName("debug")
        }
        // Made-up data, no network, beside the real app: ./gradlew assembleDemo.
        create("demo") {
            initWith(getByName("release"))
            applicationIdSuffix = ".demo"
            matchingFallbacks += "release"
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
        // Native libraries stay uncompressed in the APK and load from it: no extracted copy on the phone (about 7 MB less in
        // total, map engine included) and no unpacking at install. The APK file itself is larger.
        jniLibs { useLegacyPackaging = false }
        resources {
            excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/**/LICENSE.txt", "/kotlin/**.kotlin_builtins", "DebugProbesKt.bin", "/META-INF/*.version")
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":site"))
    implementation(project(":design"))
    implementation(project(":feature:shared"))
    implementation(project(":feature:members"))
    implementation(project(":feature:profile"))
    implementation(project(":feature:chat"))
    implementation(project(":feature:map"))
    implementation(project(":feature:videos"))
    implementation(project(":feature:account"))
    implementation(libs.coil.okhttp)
    implementation(libs.maplibre)
    implementation(libs.media3.okhttp)
    implementation(libs.lifecycle.process)
    implementation(libs.work)
    implementation(libs.room.runtime)
    implementation(libs.core.ktx)
}
