plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(21) }

dependencies {
    api(libs.coroutines.core)
    // The chat cache stores these models as they are: only the annotations, read by Room in :feature:chat.
    compileOnly(libs.room.common)
}
