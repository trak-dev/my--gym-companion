import java.util.Properties

// AGP 9 built-in Kotlin: no org.jetbrains.kotlin.android here. The Compose compiler
// plugin is still applied explicitly; its version follows the Kotlin version.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Optional release signing. Create <repo root>/keystore.properties (gitignored) with:
//   storeFile=<path relative to the repo root, or absolute>
//   storePassword=...
//   keyAlias=...
//   keyPassword=...
// Without that file the release build still succeeds and produces an unsigned APK.
val keystorePropertiesFile = layout.settingsDirectory.file("keystore.properties").asFile
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.isFile) {
        keystorePropertiesFile.inputStream().use(::load)
    }
}

android {
    namespace = "dev.trak.mygymcompanion"

    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "dev.trak.mygymcompanion"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        if (keystorePropertiesFile.isFile) {
            create("release") {
                storeFile = rootDir.resolve(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Its own id: a debug build installs next to the release one instead of asking to
            // uninstall it (different signature), which would wipe the user's data.
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // null when keystore.properties is absent -> unsigned release APK.
            signingConfig = signingConfigs.findByName("release")
        }
    }

    // Kotlin's jvmTarget follows targetCompatibility with built-in Kotlin.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // The app is French only: drop the other translations shipped by the libraries.
    androidResources {
        localeFilters += "fr"
    }
}

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
