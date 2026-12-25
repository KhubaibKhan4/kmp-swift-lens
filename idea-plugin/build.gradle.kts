import java.util.Properties
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.intellij.platform)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_21
        // 2025.1 (since-build 251) bundles Kotlin 2.1; stay at or below it.
        apiVersion = KotlinVersion.KOTLIN_2_1
        languageVersion = KotlinVersion.KOTLIN_2_2
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

// A local Android Studio / IntelliJ (from -P, ~/.gradle/gradle.properties or the git-ignored local.properties),
// otherwise IntelliJ IDEA is downloaded (CI).
val localIdePath: String? = providers.gradleProperty("swiftlens.ideaLocalPath").orNull
    ?: rootProject.file("local.properties").takeIf { it.isFile }?.let { file ->
        Properties().apply { file.reader().use { load(it) } }.getProperty("swiftlens.ideaLocalPath")
    }
val localIde: String? = localIdePath?.takeIf { file(it).exists() }

dependencies {
    // The IDE provides the Kotlin stdlib and the Kotlin PSI.
    implementation(project(":rules")) { exclude(group = "org.jetbrains.kotlin") }
    implementation(project(":kotlin-source")) { exclude(group = "org.jetbrains.kotlin") }

    intellijPlatform {
        if (localIde != null) local(localIde) else intellijIdea(providers.gradleProperty("swiftlens.ciPlatformVersion").get())
        bundledPlugin("org.jetbrains.kotlin")
        testFramework(TestFrameworkType.Platform)
        pluginVerifier()
        zipSigner()
    }
    testImplementation(project(":groundtruth")) { exclude(group = "org.jetbrains.kotlin") }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.opentest4j:opentest4j:1.3.0")
}

/** The newest section of CHANGELOG.md as HTML, for the Marketplace "What's New" tab. */
val changeNotesHtml = providers.fileContents(rootProject.layout.projectDirectory.file("CHANGELOG.md")).asText.map { md ->
    val section = md.substringAfter("\n## ").substringAfter("\n").substringBefore("\n## ").trim()
    // A bullet goes on over its indented lines; text is HTML-escaped and `code` becomes <code>.
    val bullets = mutableListOf<String>()
    for (line in section.lines()) when {
        line.startsWith("- ") -> bullets += line.removePrefix("- ").trim()
        line.isNotBlank() && bullets.isNotEmpty() -> bullets[bullets.size - 1] += " " + line.trim()
    }
    fun html(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace(Regex("`([^`]+)`"), "<code>$1</code>").replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>")
    "<ul>" + bullets.joinToString("") { "<li>${html(it)}</li>" } + "</ul>"
}

intellijPlatform {
    buildSearchableOptions = false
    instrumentCode = false

    pluginConfiguration {
        // Permanent once published on Marketplace.
        id = "io.github.khubaibkhan4.kmpswiftlens"
        name = "KMP Swift Lens"
        version = project.version.toString()
        changeNotes = changeNotesHtml
        vendor {
            name = providers.gradleProperty("swiftlens.vendorName")
            url = providers.gradleProperty("swiftlens.vendorUrl")
        }
        ideaVersion {
            sinceBuild = "251"
            untilBuild = provider { null }
        }
    }

    // ./gradlew :idea-plugin:signPlugin — values come from CI secrets, never from files in the repo.
    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }

    // ./gradlew :idea-plugin:publishPlugin — needs a JetBrains Marketplace permanent token.
    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
    }

    pluginVerification {
        ides {
            if (localIde != null) local(localIde)
            if (providers.gradleProperty("swiftlens.verifyRecommended").orNull == "true") recommended()
            // e.g. -Pswiftlens.verifyIdes=IU:2025.1.7.2,IU:2025.2.6.3 to reproduce a Marketplace verification report.
            providers.gradleProperty("swiftlens.verifyIdes").orNull?.split(',')?.filter { it.isNotBlank() }?.forEach {
                val (type, version) = it.trim().split(':')
                create(type, version)
            }
            // IDEs already unpacked on this machine: -Pswiftlens.verifyLocal=/path/to/ide[,/path/to/ide...]
            providers.gradleProperty("swiftlens.verifyLocal").orNull?.split(',')?.filter { it.isNotBlank() }?.forEach { local(it.trim()) }
        }
    }
}

// Keep 21 so the plugin also loads in 2025.x IDEs that run on JBR 21.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_21)
    compilerOptions.jvmDefault.set(org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode.NO_COMPATIBILITY)
}

// ./gradlew :idea-plugin:runIde -Pswiftlens.openProject=/path/to/project opens that project in the sandbox IDE.
tasks.named<org.jetbrains.intellij.platform.gradle.tasks.RunIdeTask>("runIde") {
    val openProject = providers.gradleProperty("swiftlens.openProject")
    argumentProviders += CommandLineArgumentProvider { listOfNotNull(openProject.orNull) }
}

tasks.named<Test>("test") {
    maxHeapSize = "2g"
    // ProjectAccuracyInIdeTest: a real module's src, its framework header, and jars its types come from.
    listOf("sources", "header", "classpath").forEach { name ->
        providers.gradleProperty("swiftlens.accuracy.$name").orNull?.let { systemProperty("swiftlens.accuracy.$name", it) }
    }
    providers.gradleProperty("swiftlens.listing").orNull?.let { systemProperty("swiftlens.listing", it) }
    val givenProject = providers.gradleProperty("swiftlens.accuracy.header").isPresent
    outputs.upToDateWhen { !givenProject }
}

tasks.named<Zip>("buildPlugin") {
    archiveBaseName.set("kmp-swift-lens")
}
