plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android { namespace = "tbn.feature.map" }

dependencies {
    implementation(project(":feature:shared"))
    implementation(libs.maplibre)
}
