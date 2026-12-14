plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android { namespace = "tbn.feature.map" }

dependencies {
    implementation(project(":design"))
    implementation(libs.maplibre)
}
