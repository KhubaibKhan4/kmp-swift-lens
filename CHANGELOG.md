# Changelog

## 0.1.2

First release.

- **Swift Lens** tool window: the Swift version of the Kotlin class, function or property under the caret, as Kotlin/Native's Objective-C export produces it. No framework build, no Xcode, on any OS.
- Warnings in the editor for what crashes or gets awkward in Swift: exceptions without `@Throws`, default arguments, renamed members, name clashes, value classes and `Result` exported as `Any`, generic interfaces.
- Quick fixes: add `@Throws`, add overloads without the default arguments, or rename an overload for Swift with `@ObjCName`.
- Notes in the tool window on `suspend` errors, boxed numbers, sealed classes and top-level functions.
- Modules without an iOS or other Apple target are left alone.
- Works in Android Studio and IntelliJ IDEA 2025.1 and newer.
