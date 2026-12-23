import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    implementation(libs.java.websocket)
    runtimeOnly(libs.slf4j.nop)
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.vosk.jvm)
}

tasks.test {
    useJUnit()
    maxParallelForks = 3
    // Optional real-recogniser test. See docs/TEST_REPORT.md.
    listOf("DUALCAM_VOSK_MODEL", "DUALCAM_SPEECH_WAV", "DUALCAM_ADLIB_AT", "DUALCAM_ADLIB_END").forEach { name ->
        providers.environmentVariable(name).orNull?.let { environment(name, it) }
    }
    testLogging { events("failed", "skipped"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
