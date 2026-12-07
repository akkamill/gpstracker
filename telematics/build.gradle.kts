import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The data format of in-car vehicle trackers (AVL records) and its conversion into
// the app's telemetry model, and the same for a phone's own GPS and motion sensors.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kover)
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    api(project(":model"))
    // distances and directions between positions, for the phone's own readings
    implementation(project(":domain"))
    implementation(project(":tracing"))
    testImplementation(libs.junit)
}
