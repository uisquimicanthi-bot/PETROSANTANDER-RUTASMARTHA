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

        // Configuración Firebase (default) inicializada por código (no requiere google-services.json en CI).
        // Sobrescribible en GitHub Actions con -PFIREBASE_PROJECT_ID=..., etc.
        val fbProjectId = ((project.findProperty("FIREBASE_PROJECT_ID") as String?) ?: "petrosantander-rutas").replace("\"", "\\\"")
        val fbApiKey = ((project.findProperty("FIREBASE_API_KEY") as String?) ?: "AIzaSyD3fFM9-sUc7Gtd5j7qJXYXnEI3naQNikc").replace("\"", "\\\"")
        val fbAppId = ((project.findProperty("FIREBASE_APP_ID") as String?) ?: "1:983546432754:web:a1ad39f829efec5251146b").replace("\"", "\\\"")
        val fbStorageBucket = ((project.findProperty("FIREBASE_STORAGE_BUCKET") as String?) ?: "petrosantander-rutas.firebasestorage.app").replace("\"", "\\\"")
        val fbSenderId = ((project.findProperty("FIREBASE_SENDER_ID") as String?) ?: "983546432754").replace("\"", "\\\"")
        val fbAuthDomain = ((project.findProperty("FIREBASE_AUTH_DOMAIN") as String?) ?: "petrosantander-rutas.firebaseapp.com").replace("\"", "\\\"")
        val fsCollection = ((project.findProperty("FIRESTORE_COLLECTION") as String?) ?: "petrosantander_shared").replace("\"", "\\\"")
        val fsLiveGpsCollection = ((project.findProperty("FIRESTORE_LIVE_GPS_COLLECTION") as String?) ?: "live_gps").replace("\"", "\\\"")
        val fsActiveServicesCollection = ((project.findProperty("FIRESTORE_ACTIVE_SERVICES_COLLECTION") as String?) ?: "active_services").replace("\"", "\\\"")

        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"$fbProjectId\"")
        buildConfigField("String", "FIREBASE_API_KEY", "\"$fbApiKey\"")
        buildConfigField("String", "FIREBASE_APP_ID", "\"$fbAppId\"")
        buildConfigField("String", "FIREBASE_STORAGE_BUCKET", "\"$fbStorageBucket\"")
        buildConfigField("String", "FIREBASE_SENDER_ID", "\"$fbSenderId\"")
        buildConfigField("String", "FIREBASE_AUTH_DOMAIN", "\"$fbAuthDomain\"")
        buildConfigField("String", "FIRESTORE_COLLECTION", "\"$fsCollection\"")
        buildConfigField("String", "FIRESTORE_LIVE_GPS_COLLECTION", "\"$fsLiveGpsCollection\"")
        buildConfigField("String", "FIRESTORE_ACTIVE_SERVICES_COLLECTION", "\"$fsActiveServicesCollection\"")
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

    // Firebase Auth + Cloud Firestore (default) sin plugin google-services obligatorio
    implementation(platform("com.google.firebase:firebase-bom:33.1.2"))
    implementation("com.google.firebase:firebase-auth-ktx")
    implementation("com.google.firebase:firebase-firestore-ktx")

    // Mapa gratuito OpenStreetMap nativo (OSMDroid) sin clave de API
    implementation("org.osmdroid:osmdroid-android:6.1.18")
}
