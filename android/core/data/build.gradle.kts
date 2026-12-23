plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// The policy-updater tests install the synthetic signed corpus from :core:policy.
sourceSets["test"].resources.srcDir("../policy/src/test/resources")

dependencies {
    implementation(project(":core:model"))
    // PolicyUpdater hands verified responses to the :core:policy runtime.
    api(project(":core:policy"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.javax.inject)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)
}
