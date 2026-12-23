plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.greyangangco.enginetest"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.greyangangco.enginetest"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        ndk { abiFilters += "arm64-v8a" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Must match rustls-platform-verifier-android in rust/Cargo.lock; the workflow checks this.
    implementation("org.rustls:rustls-platform-verifier:0.2.0")
}
