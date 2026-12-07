import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

/**
 * The key that signs release builds. It is never committed: locally it is read from
 * keystore.properties in the project folder (see keystore.properties.example), on a build
 * server from the RELEASE_* environment variables.
 */
class ReleaseSigning(
    val storeFile: String?,
    val storePassword: String?,
    val keyAlias: String?,
    val keyPassword: String?,
)

val releaseSigning: ReleaseSigning = run {
    val properties = Properties()
    providers.fileContents(rootProject.layout.projectDirectory.file("keystore.properties"))
        .asText.orNull?.let { properties.load(it.reader()) }
    fun value(key: String, env: String): String? {
        val fromFile: String? = properties.getProperty(key)
        return if (!fromFile.isNullOrBlank()) fromFile else providers.environmentVariable(env).orNull
    }
    ReleaseSigning(
        storeFile = value("storeFile", "RELEASE_STORE_FILE"),
        storePassword = value("storePassword", "RELEASE_STORE_PASSWORD"),
        keyAlias = value("keyAlias", "RELEASE_KEY_ALIAS"),
        keyPassword = value("keyPassword", "RELEASE_KEY_PASSWORD"),
    )
}

android {
    namespace = "com.example.gpstracker"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.gpstracker"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // The project's server. For the server in Docker on this computer, run
        // "adb reverse tcp:8080 tcp:8080" once per device start: the device's localhost:8080 then
        // leads to this computer, for the emulator and a USB phone alike. (Android 17 blocks apps
        // from local network addresses such as 10.0.2.2 without an extra permission.)
        // For another server, build with -PserverUrl=https://...
        val serverUrl = providers.gradleProperty("serverUrl").getOrElse("http://localhost:8080")
        buildConfigField("String", "SERVER_URL", "\"$serverUrl\"")

        // The sign-in service (Keycloak) and its realm. Locally it runs next to the server in
        // Docker on port 8180 ("adb reverse tcp:8180 tcp:8180"); build with -PsignInUrl=https://...
        // for another one. It must be the same address the server trusts (OIDC_ISSUER).
        val signInUrl = providers.gradleProperty("signInUrl").getOrElse("http://localhost:8180/realms/drivemetrics")
        buildConfigField("String", "SIGN_IN_URL", "\"$signInUrl\"")
        // the sign-in page returns to the app through this address: <scheme>:/oauth2redirect
        manifestPlaceholders["appAuthRedirectScheme"] = "com.example.gpstracker"
    }

    signingConfigs {
        // Only when a key is set up; otherwise the release APK comes out unsigned (as on CI).
        if (releaseSigning.storeFile != null) {
            create("release") {
                storeFile = file(releaseSigning.storeFile)
                storePassword = releaseSigning.storePassword
                keyAlias = releaseSigning.keyAlias
                keyPassword = releaseSigning.keyPassword
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            optimization {
                // R8 shrinks and optimizes all code and removes unused resources.
                enable = true
            }
        }
    }
    splits {
        // The street map brings native code for each processor type (about 12 MB each).
        // One APK per type keeps each download small; a phone needs arm64-v8a, an emulator x86_64.
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    sourceSets {
        // Exported database schemas, so migration tests can open older versions.
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

ksp {
    // Every database version's schema is exported and committed; migrations are checked against it.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(project(":tracing"))
    implementation(project(":domain"))
    implementation(project(":telematics"))
    implementation(project(":simulator"))
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)
    implementation(platform(libs.ktor.bom))
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.maplibre.android)
    // sign-in with OAuth 2.0 / OpenID Connect in a browser tab, with PKCE
    implementation(libs.appauth)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.koin.bom))
    testImplementation(libs.koin.test)
    testImplementation(libs.koin.test.junit4)
    testImplementation(platform(libs.ktor.bom))
    testImplementation(libs.ktor.client.mock)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
