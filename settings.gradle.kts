pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "kmp-swift-lens"

// Pure rules: a model of exported Kotlin declarations -> the Swift API iOS sees, plus the problems in it.
include(":rules")
// Reads a framework's Objective-C header (the compiler's real output) into the same Swift API model.
include(":groundtruth")
// Kotlin PSI -> rules model. Shared by the IDE plugin and the headless accuracy tests.
include(":kotlin-source")
if (providers.gradleProperty("swiftlens.skipIdea").orNull != "true") include(":idea-plugin")
