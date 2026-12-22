plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.example.antigravitylimits"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.antigravitylimits"
        minSdk = 26
        targetSdk = 36
        versionCode = 11
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing is opt-in and sourced only from the caller's environment.
    // No keystore paths, aliases, or passwords are stored in the repository.
    val releaseKeystore = providers.environmentVariable("ANTIGRAVITY_RELEASE_KEYSTORE").orNull
    val releaseAlias = providers.environmentVariable("ANTIGRAVITY_RELEASE_ALIAS").orNull
    val releaseStorePassword = providers.environmentVariable("ANTIGRAVITY_RELEASE_STORE_PASSWORD").orNull
    val releaseKeyPassword = providers.environmentVariable("ANTIGRAVITY_RELEASE_KEY_PASSWORD").orNull
    val signingConfigured = listOf(releaseKeystore, releaseAlias, releaseStorePassword, releaseKeyPassword).all { !it.isNullOrBlank() }

    signingConfigs {
        if (signingConfigured) {
            create("releaseFromEnvironment") {
                storeFile = file(requireNotNull(releaseKeystore))
                storePassword = requireNotNull(releaseStorePassword)
                keyAlias = requireNotNull(releaseAlias)
                keyPassword = requireNotNull(releaseKeyPassword)
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (signingConfigured) {
                signingConfig = signingConfigs.getByName("releaseFromEnvironment")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
      compose = true
      aidl = false
      buildConfig = true
      shaders = false
    }

    sourceSets {
        getByName("main") {
            assets.srcDir(file("build/generated/assets/manual"))
        }
    }

    packaging {
      jniLibs {
        useLegacyPackaging = true
      }
    }
}

val syncUserManualTask = tasks.register<Copy>("syncUserManual") {
    description = "Copies canonical docs/USER_MANUAL.md into generated build assets directory"
    from(rootProject.file("docs/USER_MANUAL.md"))
    into(layout.buildDirectory.dir("generated/assets/manual"))
}

tasks.named("preBuild") {
    dependsOn(syncUserManualTask)
}

tasks.configureEach {
    if (name != "syncUserManual" && (name.contains("Asset", ignoreCase = true) || name.contains("Assets", ignoreCase = true))) {
        dependsOn(syncUserManualTask)
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose UI
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons)

  // Glance AppWidgets
  implementation(libs.androidx.glance)
  implementation(libs.androidx.glance.appwidget)
  implementation(libs.androidx.glance.material3)

  // WorkManager & Background Sync
  implementation(libs.androidx.work.runtime.ktx)

  // Persistence & DataStore
  implementation(libs.androidx.datastore.preferences)

  // Networking & Serialization
  implementation(libs.okhttp)
  implementation(libs.okhttp.logging)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.play.services.code.scanner)
  implementation("androidx.camera:camera-camera2:1.4.2")
  implementation("androidx.camera:camera-lifecycle:1.4.2")
  implementation("androidx.camera:camera-view:1.4.2")
  implementation("com.google.mlkit:barcode-scanning:17.3.0")
  implementation("androidx.graphics:graphics-path:1.1.0")

  // Tooling & Testing
  debugImplementation(libs.androidx.compose.ui.tooling)
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)
}
