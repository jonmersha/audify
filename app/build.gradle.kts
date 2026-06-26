import java.util.Properties

plugins {
    alias(libs.plugins.android.application)

    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.devtools.ksp)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.google.services)
    alias(libs.plugins.secrets)
}

// ── Signing helpers ──────────────────────────────────────────────────────────
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) load(f.inputStream())
}

fun localProp(key: String, envKey: String = key): String? =
    System.getenv(envKey) ?: localProps.getProperty(key)

// Load .env properties to use in manifestPlaceholders
val envProps = Properties().apply {
    val f = rootProject.file(".env")
    if (f.exists()) load(f.inputStream())
}

// ── Android configuration ────────────────────────────────────────────────────
android {
    namespace = "com.besheger.book"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.besheger.book"
        minSdk = 24
        targetSdk = 37
        versionCode = 3
        versionName = "1.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Inject AdMob App ID into Manifest
        val admobAppId = System.getenv("ADMOB_APP_ID") ?: envProps.getProperty("ADMOB_APP_ID") ?: "ca-app-pub-3940256099942544~3347511713"
        manifestPlaceholders["ADMOB_APP_ID"] = admobAppId
    }

    signingConfigs {
        create("release") {
            storeFile     = file(localProp("signing.storeFile", "KEYSTORE_PATH") ?: "/Users/yohannes/audifykey.jks")
            storePassword = localProp("signing.storePassword", "KEYSTORE_PASSWORD")
            keyAlias      = localProp("signing.keyAlias",      "KEY_ALIAS") ?: "key0"
            keyPassword   = localProp("signing.keyPassword",   "KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isCrunchPngs     = false
            isMinifyEnabled  = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose     = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

// Ensure the build uses a full JDK 17 (includes jlink)
kotlin {
    jvmToolchain(17)
}

// Configure the Secrets Gradle Plugin
secrets {
    propertiesFileName        = ".env"
    defaultPropertiesFileName = ".env.example"
}

dependencies {
    // Dependency constraints for 16 KB page-size-aligned native libs
    constraints {
        implementation("androidx.graphics:graphics-path:1.0.1") {
            because("Forces 16 KB page-size aligned libandroidx.graphics.path.so")
        }
        implementation("androidx.datastore:datastore:1.1.1") {
            because("Forces 16 KB page-size aligned libdatastore_shared_counter.so")
        }
        implementation("androidx.datastore:datastore-preferences:1.1.1") {
            because("Forces 16 KB page-size aligned libdatastore_shared_counter.so")
        }
    }

    implementation(platform(libs.androidx.compose.bom))
    implementation(platform(libs.firebase.bom))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)

    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)

    implementation(libs.firebase.ai)
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.inappmessaging.display)

    implementation(libs.play.services.ads)
    // Use AndroidX Credential Manager for Google Sign-In
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    implementation(libs.gson)
    implementation(libs.moshi.kotlin)
    ksp(libs.moshi.kotlin.codegen)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)

    implementation(libs.pdfbox.android)
    implementation(libs.jsoup)
    implementation(libs.mlkit.language.id)

    implementation(libs.coil.compose)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.core)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.runner)

    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
