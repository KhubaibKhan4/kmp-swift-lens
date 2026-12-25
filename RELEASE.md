# Releasing KMP Swift Lens

## Your steps (accounts and decisions only you can make)

- [ ] **Try it in the IDE** on a real project: `./gradlew :idea-plugin:runIde -Pswiftlens.openProject=/path/to/project`.
- [ ] **GitHub repo** `KhubaibKhan4/kmp-swift-lens`, public: the vendor link on the Marketplace points to it
      (`swiftlens.vendorUrl`). Commits before `release-prep` carry this Mac's hostname as the author email.
- [x] **License**: Apache 2.0, as the other plugins. The Marketplace needs the public repo as its source code link.
- [ ] **Upload** `idea-plugin/build/distributions/kmp-swift-lens-<version>.zip` at plugins.jetbrains.com → Upload plugin.
      The first version has to be uploaded by hand; the plugin id `io.github.khubaibkhan4.kmpswiftlens` is permanent.
- [ ] Add the four `docs/screenshots/*.png` (2560×1600, twice the Marketplace's 1280×800) in order, and paste `docs/marketplace/privacy-policy.html` into the privacy policy field.
- [ ] Tag `v<version>` and make a GitHub release with the zip.

## Build steps

- [ ] `CHANGELOG.md`: the newest section becomes "What's New".
- [ ] `./gradlew build :idea-plugin:verifyPlugin -Pswiftlens.verifyRecommended=true` (downloads several GB of IDEs), or
      `-Pswiftlens.verifyLocal=<ide>[,<ide>...]` with IDEs already on disk. **Always include a 2025.x IDE**: Kotlin's
      Analysis API differs between 2025.x and 2026.2 (see `KotlinAnalysis.java`).
- [ ] `./gradlew :idea-plugin:buildPlugin`
- [ ] Screenshots: `./gradlew :idea-plugin:test --tests '*ListingRender*' -Pswiftlens.listing=true`, then
      `python3 tools/listing/make_listing.py idea-plugin/build/listing docs` (also writes `docs/banner.png`, 1920×1080).

## Marketplace listing

**Name:** KMP Swift Lens

**Tags:** Kotlin Multiplatform, Swift, iOS, Kotlin/Native, Inspection

**Description:** from `plugin.xml`. **Privacy:** no data collected, no network use (`PRIVACY.md`).
