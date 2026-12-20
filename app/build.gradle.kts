plugins { id("com.android.application") }

val workflowRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
val workflowRunAttempt = System.getenv("GITHUB_RUN_ATTEMPT")?.toIntOrNull() ?: 1
val releaseVersionCode = 1000 + workflowRunNumber * 100 + workflowRunAttempt
val releaseVersionName = "0.2.$workflowRunNumber.$workflowRunAttempt"
val signingStoreFile = System.getenv("NNBBOT_SIGNING_STORE_FILE")

android {
    namespace = "com.nbbot"
    compileSdk = 36
    defaultConfig {
        // Keep this package ID stable so updates are installed over the current app.
        applicationId = "com.nbbot.debug"
        minSdk = 26
        targetSdk = 36
        versionCode = releaseVersionCode
        versionName = releaseVersionName
        ndk { abiFilters += setOf("arm64-v8a", "armeabi-v7a") }
    }
    signingConfigs {
        create("release") {
            if (!signingStoreFile.isNullOrBlank()) {
                storeFile = file(signingStoreFile)
                storeType = System.getenv("NNBBOT_SIGNING_STORE_TYPE")
                storePassword = System.getenv("NNBBOT_SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("NNBBOT_SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("NNBBOT_SIGNING_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.work:work-runtime-ktx:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.opencv:opencv:4.14.0")
    testImplementation("junit:junit:4.13.2")
    // Local JVM tests need a real org.json implementation; android.jar exposes mock stubs.
    testImplementation("org.json:json:20240303")
}
