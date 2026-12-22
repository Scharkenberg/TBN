plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android { namespace = "tbn.feature.members" }

dependencies {
    implementation(project(":feature:shared"))
}
