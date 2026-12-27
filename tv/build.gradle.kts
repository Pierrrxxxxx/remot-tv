plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.remottv.tv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.remottv.tv"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
    }

    val envKsPath = System.getenv("KEYSTORE_FILE")
    val envKsPassword = System.getenv("KEYSTORE_PASSWORD")
    val envKsAlias = System.getenv("KEY_ALIAS")
    val envKeyPassword = System.getenv("KEY_PASSWORD")

    signingConfigs {
        if (!envKsPath.isNullOrBlank() && file(envKsPath).exists() && !envKsPassword.isNullOrBlank() && !envKsAlias.isNullOrBlank()) {
            create("release") {
                storeFile = file(envKsPath)
                storePassword = envKsPassword
                keyAlias = envKsAlias
                keyPassword = envKeyPassword ?: envKsPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            isMinifyEnabled = false
        }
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
}
