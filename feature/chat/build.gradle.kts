plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "tbn.feature.chat"
    ndkVersion = "30.0.16248370"
    // Same ABIs as the app's splits.
    defaultConfig { ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") } }
    // LAME (third_party/lame) as a shared library, for the LGPL.
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }
}

// Room writes each schema version here; the files are kept in git so migrations can be checked and generated.
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(project(":feature:shared"))
    implementation(libs.core.ktx)
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
}