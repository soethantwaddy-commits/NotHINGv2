plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Keep CI buildable before the project owner supplies their private config.
// When app/google-services.json is present locally, the plugin generates the
// Firebase resources required by the Android SDK.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "com.nothing.meshlink"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nothing.meshlink"
        minSdk = 26
        targetSdk = 32
        versionCode = 2
        versionName = "1.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")

    // Firebase platform for the Internet-first MeshLink services.
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-storage")
    implementation("com.google.firebase:firebase-messaging")
    implementation("com.google.firebase:firebase-functions")
    implementation("com.google.android.gms:play-services-auth:21.3.0")

    testImplementation("junit:junit:4.13.2")
}
