plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// Code both apps run: sensors and aim (motion/), the protocol v1 codec (proto/),
// the three Bluetooth links (ble/) and PointerRuntime. Each app keeps its own
// UI, foreground service and manifest. Lint for this code runs from the apps
// (`checkDependencies`), against each app's merged manifest.
android {
    namespace = "dev.wearpointer.shared"
    compileSdk = 35

    defaultConfig {
        minSdk = 33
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
    // PointerRuntime.state is a StateFlow, so coroutines are part of this module's API.
    api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
}
