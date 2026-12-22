<div align="center">

<img src="idea-plugin/src/main/resources/META-INF/pluginIcon.svg" width="96" alt="KMP Swift Lens icon">

# KMP Swift Lens

**See your Kotlin the way iOS sees it.**

An Android Studio and IntelliJ IDEA plugin (2025.1 or newer) for Kotlin Multiplatform developers whose shared code is
used from Swift.

<img src="docs/banner.png" alt="KMP Swift Lens: your Kotlin, seen from Swift" width="900">

</div>

## Features

- **Swift Lens** tool window: the Swift version of the declaration under the caret, as Kotlin/Native's Objective-C
  export produces it. No framework build, no Xcode, works on any OS.
- Warnings in the editor for what crashes or gets awkward in Swift, with quick fixes:
  - an exception without `@Throws` crashes the iOS app → **Add @Throws**
  - default arguments don't exist in Swift → **Add overloads**
  - overloads that clash (`add(amount_:)`) → **Rename for Swift with @ObjCName**
  - renamed members (`copy` → `doCopy()`, `description` → `description_`), value classes and `Result` exported as
    `Any`, generic interfaces erased.
- Notes in the tool window: `suspend` errors, boxed numbers, sealed classes, top-level functions.
- Modules without an iOS or other Apple target are left alone.

<img src="docs/screenshots/01-swift-lens.png" alt="Kotlin code in the editor next to its Swift version in the Swift Lens tool window" width="900">

<img src="docs/screenshots/02-quick-fixes.png" alt="A function that crashes the iOS app, before and after adding @Throws" width="900">

<img src="docs/screenshots/03-swift-names.png" alt="A sealed interface and the class names Swift sees" width="900">

<img src="docs/screenshots/04-surprises.png" alt="Renamed members, a clashing overload and a Result that becomes Any" width="900">

## What it doesn't cover yet

- It predicts the **Objective-C export**, the one projects use by default. Kotlin's newer Swift export and SKIE change
  some of what Swift sees.
- One Gradle module at a time: classes another module adds to the framework with `export(...)` aren't listed.

## How it works

| Module | |
|---|---|
| `rules` | Pure Kotlin. Exported declarations → the Swift API, plus the problems in it. |
| `kotlin-source` | Kotlin PSI → `rules` model. Used by the IDE plugin and the headless tests. |
| `groundtruth` | Reads a real framework header into the same Swift API model, to measure accuracy. |
| `idea-plugin` | Tool window, inspection, quick fixes; types come from the Kotlin plugin's Analysis API. |
| `sample` | A KMP project whose iOS framework header is the ground truth (`groundtruth/src/test/resources/Shared.h`). |

The accuracy test predicts the sample's Swift API from its Kotlin source and requires every declaration to match the
compiler's header: **137/137**. `ProjectAccuracyInIdeTest` does the same for any project.

## Development

```bash
./gradlew test                                   # rules, accuracy, IDE tests
./gradlew :idea-plugin:runIde -Pswiftlens.openProject=/path/to/kmp/project
./gradlew -p sample linkDebugFrameworkIosSimulatorArm64   # refresh the ground truth (macOS)
cp sample/build/bin/iosSimulatorArm64/debugFramework/Shared.framework/Headers/Shared.h groundtruth/src/test/resources/
```

Set your IDE in the git-ignored `local.properties`: `swiftlens.ideaLocalPath=/Applications/Android Studio.app`.
Releasing is described in [RELEASE.md](RELEASE.md).

## License

[Apache License 2.0](LICENSE) © 2026 Khubaib Khan
