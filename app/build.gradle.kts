plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.android)
  alias(libs.plugins.kotlin.compose)
}

android {
  namespace = "rx.beta.blocker"
  compileSdk = 36

  defaultConfig {
    applicationId = "rx.beta.blocker"
    // Phase 6B (D24): raised from 23. The only devices are Android 13 and 16; the
    // autofill framework starts at API 26 and ViewNode.getWebScheme needs 28, so a
    // lower floor would only add version guards on every autofill call.
    minSdk = 28
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

  dependenciesInfo {
    includeInApk = false
    includeInBundle = false
  }

  packaging {
    resources {
      // Bouncy castle bug https://github.com/bcgit/bc-java/issues/1685
      pickFirsts.add("META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }
  }
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.compose.foundation)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.runtime)
  implementation(libs.androidx.activity.compose)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.android)
  // Engine vendored from KeePassDX (KDBX, merge, TOTP, native crypto)
  implementation(project(":database"))

  // Koofr sync (Phase 2). Retrofit 3.0.0 keeps the retrofit2.* package names and brings OkHttp 4.12.
  implementation(libs.retrofit)
  implementation(libs.retrofit.converter.gson)

  // Biometric unlock (Phase 5B, plan section 7 task 1, D6): BiometricPrompt needs a
  // FragmentActivity and brings androidx.fragment transitively.
  implementation(libs.androidx.biometric)

  testImplementation(libs.junit)
}
