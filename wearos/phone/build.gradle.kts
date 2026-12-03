import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Same upload keystore as :app: with the same package name both builds belong
// to one Play listing, and Play accepts only that listing's upload key.
val keystorePropsFile = rootProject.file("key.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.isFile) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}
val hasReleaseKeystore = keystorePropsFile.isFile &&
    !keystoreProps.getProperty("storeFile").isNullOrBlank()

android {
    namespace = "dev.wearpointer.phone"
    // Google Play has required target API 36 for phone apps since 31 August 2026.
    // AGP 8.7.3 predates API 36; gradle.properties suppresses its warning.
    compileSdk = 36

    defaultConfig {
        // Not decided yet: the same package as the watch app puts the phone
        // build into the watch app's Play listing (debug dev.wearpointer,
        // release dev.wearpointer.app). A separate listing needs another id here.
        applicationId = "dev.wearpointer"
        minSdk = 33
        targetSdk = 36
        // Version codes are unique across form factors in one listing:
        // phone builds use 1001 and up, watch builds stay below 1000.
        versionCode = 1001
        versionName = "0.4.0"
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            applicationIdSuffix = ".app"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    lint {
        // Dependency bumps are done deliberately with a device retest, not by lint.
        disable += "GradleDependency"
        abortOnError = true
        // Lint the shared sensor, protocol and Bluetooth code against this app's manifest too.
        checkDependencies = true
    }
}

composeCompiler {
    // PointerRuntime.UiState lives in :shared now; see compose-stability.conf.
    stabilityConfigurationFile = rootProject.layout.projectDirectory.file("compose-stability.conf")
}

dependencies {
    implementation(project(":shared"))

    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
}
