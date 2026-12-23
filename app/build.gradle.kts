plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.greyangangco.enginetest"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.greyangangco.enginetest"
        // Android 14 is the first with user-initiated data transfer jobs.
        minSdk = 34
        targetSdk = 36
        versionCode = 3
        versionName = "0.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Phones by default; the emulator test passes -Pabi=x86_64.
        ndk { abiFilters += providers.gradleProperty("abi").getOrElse("arm64-v8a") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Must match rustls-platform-verifier-android in rust/Cargo.lock; the workflow checks this.
    implementation("org.rustls:rustls-platform-verifier:0.2.0")
    // Used by the Kotlin code UniFFI generates.
    implementation("net.java.dev.jna:jna:5.19.1@aar")
    implementation("androidx.annotation:annotation:1.9.1")

    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
