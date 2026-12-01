plugins {
    id("com.android.application") version "9.0.0"
}
val licenseAssets = tasks.register<Sync>("bundlePhoneEqLicenses") {
    from(rootProject.file("LICENSE"), rootProject.file("LICENSE-APACHE-2.0.txt"), rootProject.file("NOTICE.md"))
    into(layout.buildDirectory.dir("generated/phone-eq-licenses/licenses"))
}
val reportClient = tasks.register<Sync>("bundleReportClient") {
    // Shared with YYEQ5K: bug reports, the website target catalog, fitter updates and file exports.
    from(listOf("ReportClient", "TargetCatalog", "OfflineFitter", "FitExports").map {
        rootProject.file("../android/src/$it.java")
    })
    into(layout.buildDirectory.dir("generated/report-client/com/yinyangeq/qudelixprobe"))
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
        versionCode = 17
        versionName = "0.3.10"
    }
    buildTypes.getByName("debug") {
        if (providers.gradleProperty("phoneEqPreview").isPresent) applicationIdSuffix = ".gainpreview"
    }
    buildFeatures {
        aidl = true
        buildConfig = true
    }
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/phone-eq-licenses").get().asFile)
    sourceSets.getByName("main").assets.srcDir(autoEqAssets.get().asFile)
    sourceSets.getByName("main").java.srcDir(layout.buildDirectory.dir("generated/report-client").get().asFile)
}
tasks.named("preBuild").configure { dependsOn(licenseAssets, reportClient, autoEqPage) }
dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
}
