plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin { jvmToolchain(21) }

application {
    mainClass = "tbn.site.RunnerKt"
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

dependencies {
    api(project(":core"))
    api(libs.okhttp)
    implementation(libs.okhttp.brotli)
    implementation(libs.serialization.json)
    implementation(libs.jsoup)
}
