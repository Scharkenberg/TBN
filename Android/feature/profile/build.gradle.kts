plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android { namespace = "tbn.feature.profile" }

dependencies {
    implementation(project(":design"))
}
