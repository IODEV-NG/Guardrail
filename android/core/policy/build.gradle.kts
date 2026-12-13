plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Pure JVM on purpose: the signed-policy verifier, index and store have no
// Android dependency, so they are unit-tested on a plain JVM with the golden
// corpus the backend producer generates (src/test/resources/grdpol).
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.javax.inject)
    testImplementation(libs.junit)
}
