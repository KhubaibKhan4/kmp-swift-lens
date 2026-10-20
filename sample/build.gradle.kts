plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    jvm()
    iosSimulatorArm64 {
        binaries.framework {
            baseName = "Shared"
        }
    }
}
