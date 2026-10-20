# KMP Swift Lens

**See your Kotlin the way iOS sees it.** An Android Studio / IntelliJ IDEA plugin for Kotlin Multiplatform
developers whose shared code is used from Swift.

- **Swift Lens** tool window: the Swift version of the declaration under the caret, as Kotlin/Native's
  Objective-C export produces it. No framework build, no Xcode, works on any OS.
- Warnings in the editor for what crashes or gets awkward in Swift, with quick fixes:
  - an exception without `@Throws` crashes the iOS app → **Add @Throws**
  - default arguments don't exist in Swift → **Add overloads**
  - renamed members (`copy` → `doCopy()`, `description` → `description_`), name clashes (`add(amount_:)`),
    value classes and `Result` exported as `Any`, generic interfaces erased, sealed classes not exhaustive.

Status: Phase 0 (spike). Not published.

## How it works

| Module | |
|---|---|
| `rules` | Pure Kotlin. Exported declarations → the Swift API, plus the problems in it. |
| `kotlin-source` | Kotlin PSI → `rules` model. Used by the IDE plugin and the headless tests. |
| `groundtruth` | Reads a real framework header into the same Swift API model, to measure accuracy. |
| `idea-plugin` | Tool window, inspection, quick fixes. |
| `sample` | A KMP project whose iOS framework header is the ground truth (`groundtruth/src/test/resources/Shared.h`). |

The accuracy test predicts the sample's Swift API from its Kotlin source and compares every declaration with the
compiler's header: currently **97/97 match**.

## Development

```bash
./gradlew test                                   # rules, accuracy, IDE tests
./gradlew :idea-plugin:runIde -Pswiftlens.openProject=/path/to/kmp/project
./gradlew -p sample linkDebugFrameworkIosSimulatorArm64   # refresh the ground truth (macOS)
cp sample/build/bin/iosSimulatorArm64/debugFramework/Shared.framework/Headers/Shared.h groundtruth/src/test/resources/
```

Set your IDE in the git-ignored `local.properties`: `swiftlens.ideaLocalPath=/Applications/Android Studio.app`.
