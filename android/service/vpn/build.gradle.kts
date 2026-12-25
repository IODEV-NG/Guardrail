import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Same source as the app's release settings: android/release.properties, or
// GUARDRAIL_POLICY_ARTIFACT_HOSTS. Comma-separated host names only.
val policyArtifactHosts: String = (
    System.getenv("GUARDRAIL_POLICY_ARTIFACT_HOSTS")
        ?: Properties().apply {
            val file = rootProject.file("release.properties")
            if (file.isFile) file.inputStream().use { load(it) }
        }.getProperty("policyArtifactHosts")
    ).orEmpty()
    .split(',')
    .map { it.trim().lowercase() }
    .filter { it.isNotEmpty() }
    .onEach { host ->
        require(Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$").matches(host)) {
            "policyArtifactHosts must be plain host names, not URLs: $host"
        }
    }
    .joinToString(",")

android {
    namespace = "com.guardrail.service.vpn"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        buildConfigField("String", "POLICY_ARTIFACT_HOSTS", "\"$policyArtifactHosts\"")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // The end-to-end DNS test reuses the synthetic signed corpus from :core:policy.
    sourceSets["test"].resources.srcDir("../../core/policy/src/test/resources")
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":core:policy"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    testImplementation(libs.junit)
}
