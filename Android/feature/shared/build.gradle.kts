plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android { namespace = "tbn.feature.shared" }

dependencies {
    api(project(":design"))
    implementation(libs.core.ktx)
}
