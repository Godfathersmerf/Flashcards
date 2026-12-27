plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.matt.appupdater"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.matt.appupdater"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("BUILD_NUMBER") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("BUILD_NUMBER") ?: "0")
    }

    buildFeatures { buildConfig = true }
    buildTypes {
        // No signingConfig: the workflow signs the release with the private key.
        release {
            isMinifyEnabled = false
            buildConfigField("String", "API", "\"https://api.github.com\"")
            manifestPlaceholders["cleartext"] = "false"
        }
        // Only for the phone test: the same app, but asking a pretend GitHub on the computer that runs the test.
        create("trial") {
            initWith(getByName("release"))
            applicationIdSuffix = ".trial"
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "API", "\"http://10.0.2.2:8765\"")
            manifestPlaceholders["cleartext"] = "true"
        }
    }
    // Android Studio's debug build talks to the real GitHub too.
    buildTypes.getByName("debug") {
        buildConfigField("String", "API", "\"https://api.github.com\"")
        manifestPlaceholders["cleartext"] = "false"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
