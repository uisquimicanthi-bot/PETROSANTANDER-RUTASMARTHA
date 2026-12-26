plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "co.petrosantander.rutas"
    compileSdk = 34

    defaultConfig {
        applicationId = "co.petrosantander.rutas"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"

        // Endpoint opcional de sincronización remota (ej. Firebase Realtime DB / REST).
        // Se puede sobrescribir en GitHub Actions con -PSYNC_BASE_URL=...
        val syncBaseUrl = ((project.findProperty("SYNC_BASE_URL") as String?) ?: "").replace("\"", "\\\"")
        buildConfigField("String", "SYNC_BASE_URL", "\"$syncBaseUrl\"")

        // Enlace opcional del Release v1.0.0 del APK para compartir desde Central/Despacho.
        // Se puede sobrescribir en GitHub Actions con -PRELEASE_APK_URL=...
        val releaseApkUrl = ((project.findProperty("RELEASE_APK_URL") as String?)
            ?: "https://github.com/petrosantander-rutas/app/releases/tag/v1.0.0").replace("\"", "\\\"")
        buildConfigField("String", "RELEASE_APK_URL", "\"$releaseApkUrl\"")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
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
    implementation("com.google.android.material:material:1.12.0")
}
