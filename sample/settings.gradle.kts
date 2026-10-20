// A standalone KMP project whose iOS framework header is the ground truth for Swift Lens's predictions.
// It is its own build so the plugin build never needs Kotlin/Native or Xcode.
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
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "swiftlens-sample"
