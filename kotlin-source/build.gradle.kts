import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_21
        // Runs inside the IDE, which bundles Kotlin 2.1 on 2025.1.
        apiVersion = KotlinVersion.KOTLIN_2_1
        languageVersion = KotlinVersion.KOTLIN_2_2
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

dependencies {
    implementation(project(":rules"))
    // Provided by the IDE's Kotlin plugin at runtime.
    compileOnly(libs.kotlin.compiler)
    testImplementation(libs.kotlin.compiler)
    testImplementation(project(":groundtruth"))
    testImplementation(kotlin("test"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    useJUnitPlatform()
}

// The accuracy test compares predictions for the sample against the sample's real header.
tasks.test {
    systemProperty("swiftlens.sampleDir", rootProject.file("sample").absolutePath)
    systemProperty("swiftlens.header", rootProject.file("groundtruth/src/test/resources/Shared.h").absolutePath)
}

// Accuracy on any project: -Pswiftlens.accuracy.sources=<src dir>[,<src dir>...] -Pswiftlens.accuracy.header=<.h>
val accuracySources: String? = providers.gradleProperty("swiftlens.accuracy.sources").orNull
val accuracyHeader: String? = providers.gradleProperty("swiftlens.accuracy.header").orNull
tasks.test {
    accuracySources?.let { systemProperty("swiftlens.accuracy.sources", it) }
    accuracyHeader?.let { systemProperty("swiftlens.accuracy.header", it) }
    // Different projects give different results: never reuse a cached run.
    val givenProject = accuracyHeader != null
    outputs.upToDateWhen { !givenProject }
}
