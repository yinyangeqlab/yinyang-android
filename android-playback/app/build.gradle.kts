plugins {
    id("com.android.application") version "9.0.0"
}
val licenseAssets = tasks.register<Sync>("bundlePhoneEqLicenses") {
    from(rootProject.file("LICENSE"), rootProject.file("LICENSE-APACHE-2.0.txt"), rootProject.file("NOTICE.md"))
    into(layout.buildDirectory.dir("generated/phone-eq-licenses/licenses"))
}
val reportClient = tasks.register<Sync>("bundleReportClient") {
    // Shared with YYEQ5K: bug reports, the website target catalog, fitter updates, file exports, the theme page and its artwork.
    from(listOf("ReportClient", "TargetCatalog", "OfflineFitter", "FitExports", "LibraryGrant", "AccountLibraryClient", "ThemePage", "ScenicSurface").map {
        rootProject.file("../android/src/$it.java")
    })
    into(layout.buildDirectory.dir("generated/report-client/com/yinyangeq/qudelixprobe"))
}
// The Rain and Forest artwork, from the one copy in YYEQ5K.
val themeArt = tasks.register<Sync>("bundleThemeArt") {
    from(rootProject.file("../android/brand/drawable-nodpi")) { include("theme_*.webp") }
    into(layout.buildDirectory.dir("generated/theme-art/drawable-nodpi"))
}
// Packages the same Auto EQ page, offline fitter, headphone catalog and LGPL engine source as YYEQ5K.
val autoEqAssets = layout.buildDirectory.dir("generated/auto-eq")
val autoEqPage = tasks.register<Exec>("bundleAutoEq") {
    val sync = rootProject.file("../android/sync")
    val output = autoEqAssets.get().asFile
    inputs.dir(sync)
    inputs.dir(rootProject.file("../work"))
    // build.mjs reads the snapshot pointer and these overrides, so they must invalidate the packaged page too.
    inputs.file(rootProject.file("../LIVE_RELEASE.json"))
    listOf("YINYANG_FITTER_SITE", "YINYANG_ENGINE_ASSETS", "YINYANG_EXPORT_SITE").forEach {
        inputs.property(it, providers.environmentVariable(it).orElse(""))
    }
    outputs.dir(output)
    doFirst { delete(output) }
    commandLine("node", File(sync, "build.mjs").path, output.path)
}
android {
    namespace = "com.superglobalpeq.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.yinyangeq.android.playback"
        minSdk = 33
        targetSdk = 36
        versionCode = 28
        versionName = "0.6.0"
        buildConfigField("String", "ACCOUNT_SITE", "\"https://yinyangeq.com\"")
        buildConfigField("String", "COMPANION_PREVIEW_PACKAGES", "\"\"")
    }
    buildTypes.getByName("debug") {
        buildConfigField("String", "COMPANION_PREVIEW_PACKAGES",
            "\"com.yinyangeq.companion.preview,com.yinyangeq.companion.gainpreview\"")
        if (providers.gradleProperty("phoneEqPreview").isPresent) applicationIdSuffix = ".gainpreview"
    }
    if (providers.gradleProperty("accountEqPreview").isPresent) {
        val debug = buildTypes.getByName("debug")
        buildTypes.create("accountPreview") {
            initWith(debug)
            applicationIdSuffix = ".accountpreview"
            buildConfigField("String", "COMPANION_PREVIEW_PACKAGES", "\"com.yinyangeq.companion.accountpreview\"")
            buildConfigField("String", "ACCOUNT_SITE", "\"http://127.0.0.1:8795\"")
        }
    }
    buildFeatures {
        aidl = true
        buildConfig = true
    }
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/phone-eq-licenses").get().asFile)
    sourceSets.getByName("main").assets.srcDir(autoEqAssets.get().asFile)
    sourceSets.getByName("main").res.srcDir(layout.buildDirectory.dir("generated/theme-art").get().asFile)
    sourceSets.getByName("main").java.srcDir(layout.buildDirectory.dir("generated/report-client").get().asFile)
}
tasks.named("preBuild").configure { dependsOn(licenseAssets, reportClient, themeArt, autoEqPage) }
dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20190722")
}


// The loopback integration suite is opt-in. All ordinary unit tests run offline.
tasks.withType<Test>().configureEach {
    systemProperty("accountFixture", providers.gradleProperty("accountFixture").orElse("false").get())
    systemProperty("accountFixturePort", providers.gradleProperty("accountFixturePort").orElse("8795").get())
}
