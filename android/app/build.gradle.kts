import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Release settings come from android/release.properties (never committed; see
// release.properties.example) or from GUARDRAIL_* environment variables, which
// win. Nothing secret is written into this file or into the repository.
// See docs/frontend-implementation/release-build.md.
val releaseProperties = Properties().apply {
    val file = rootProject.file("release.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}

fun releaseSetting(key: String): String? {
    val envName = "GUARDRAIL_" + key.replace(Regex("([a-z])([A-Z])"), "$1_$2").uppercase()
    return (System.getenv(envName) ?: releaseProperties.getProperty(key))
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
}

val releaseApiBaseUrl: String = releaseSetting("apiBaseUrl").orEmpty().trimEnd('/')
val releaseStoreFile: File? = releaseSetting("storeFile")?.let { rootProject.file(it) }
val releaseSigningReady: Boolean = releaseStoreFile != null &&
    releaseSetting("storePassword") != null &&
    releaseSetting("keyAlias") != null &&
    releaseSetting("keyPassword") != null

android {
    namespace = "com.guardrail.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.guardrail.android"
        minSdk = 26
        targetSdk = 35
        versionCode = releaseSetting("versionCode")?.toInt() ?: 1
        versionName = releaseSetting("versionName") ?: "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    flavorDimensions += "environment"
    productFlavors {
        create("development") {
            dimension = "environment"
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            buildConfigField("String", "API_BASE_URL", "\"http://10.0.2.2:8000\"")
            buildConfigField("boolean", "DEMO_MODE", "true")
        }
        create("production") {
            dimension = "environment"
            // Empty unless release.properties or GUARDRAIL_API_BASE_URL sets it.
            // An empty URL fails closed: the app shows a build notice, never
            // development fixtures. A release build refuses to start without it.
            buildConfigField("String", "API_BASE_URL", "\"$releaseApiBaseUrl\"")
            buildConfigField("boolean", "DEMO_MODE", "false")
        }
    }

    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseSetting("storePassword")
                keyAlias = releaseSetting("keyAlias")
                keyPassword = releaseSetting("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            if (releaseSigningReady) {
                signingConfig = signingConfigs.getByName("release")
            }
            // Shrinking stays off until a minified build has been tested on a
            // phone (Hilt, Compose and the VPN service need keep rules checked).
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/LICENSE*"
            excludes += "/META-INF/NOTICE*"
        }
    }

    testOptions {
        animationsDisabled = true
    }
}

// A production release is the APK people install, so it must point at a real
// HTTPS backend and carry the owner's signature. Fail before building instead
// of producing an APK that cannot connect or cannot be updated later.
// `preProductionReleaseBuild` runs first for both the APK and the bundle.
tasks.configureEach {
    if (name == "preProductionReleaseBuild") {
        doFirst {
            if (!releaseApiBaseUrl.startsWith("https://")) {
                throw GradleException(
                    "Set apiBaseUrl (an https:// address) in android/release.properties " +
                        "or GUARDRAIL_API_BASE_URL before building a production release.",
                )
            }
            if (!releaseSigningReady) {
                throw GradleException(
                    "Set storeFile, storePassword, keyAlias and keyPassword in " +
                        "android/release.properties (or GUARDRAIL_* variables) to sign the release.",
                )
            }
            if (releaseStoreFile?.isFile != true) {
                throw GradleException("The release keystore named by storeFile does not exist.")
            }
        }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":core:designsystem"))
    implementation(project(":feature:auth"))
    implementation(project(":feature:onboarding"))
    implementation(project(":feature:home"))
    implementation(project(":feature:activity"))
    implementation(project(":feature:contacts"))
    implementation(project(":feature:settings"))
    implementation(project(":service:vpn"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.foundation)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
