import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

plugins {
    id("com.android.application")
}

// Firebase config is per-developer and gitignored; without it the Firebase plugins would fail the
// build, so they are only applied when google-services.json is present (Telemetry no-ops otherwise).
// plugins {} can't be conditional, so they go through pluginManager; the versions come from the
// root build's `apply false` declarations.
val hasFirebaseConfig = file("google-services.json").exists()
if (hasFirebaseConfig) {
    pluginManager.apply("com.google.gms.google-services")
    pluginManager.apply("com.google.firebase.crashlytics")
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.landenlabs.homewx"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.landenlabs.all_homewx"
        minSdk = 28 // wxdata's AAR declares minSdk 28 (see wxdata-integration-notes.md)
        targetSdk = 37
        versionCode = 61208
        versionName = "6.12.08"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // GOVEE_API_KEY / WYZE_USER / WYZE_PWD / SUN_API_KEY (the WxData key) are per build type (see buildTypes): debug seeds them
        // from local.properties, release ships empty and the user enters them in Settings.

        // NEST_* (Google Nest thermostat) fields are set per variant in androidComponents below:
        // only wxdata debug builds carry the local.properties values.

        val buildTime = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        buildConfigField("String", "BUILD_TIME", "\"$buildTime\"")
    }

    // Release signing (upload key) comes from the gitignored local.properties, or from environment
    // variables of the same names (GitHub Actions, see .github/workflows/release-standard.yml):
    //   RELEASE_STORE_FILE, RELEASE_STORE_PASSWORD, RELEASE_KEY_ALIAS, RELEASE_KEY_PASSWORD
    // When RELEASE_STORE_FILE is absent (other clones, CI without secrets) release builds stay
    // unsigned rather than failing; Android Studio's "Generate Signed Bundle" still works either way.
    fun signingProp(key: String): String? =
        localProperties.getProperty(key) ?: System.getenv(key)?.takeIf { it.isNotEmpty() }
    val releaseStoreFile = signingProp("RELEASE_STORE_FILE")
    if (releaseStoreFile != null) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = signingProp("RELEASE_STORE_PASSWORD")
                keyAlias = signingProp("RELEASE_KEY_ALIAS")
                keyPassword = signingProp("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        // Default (first-run) credentials for the Credentials & Feeds dialogs in Settings; see
        // CredentialStore. Only debug builds read local.properties - a release bundle must never
        // carry anyone's personal keys.
        debug {
            for (key in listOf("GOVEE_API_KEY", "WYZE_USER", "WYZE_PWD", "SUN_API_KEY")) {
                val value = (localProperties.getProperty(key) ?: "").replace("\\", "\\\\").replace("\"", "\\\"")
                buildConfigField("String", key, "\"$value\"")
            }
        }
        release {
            for (key in listOf("GOVEE_API_KEY", "WYZE_USER", "WYZE_PWD", "SUN_API_KEY")) {
                buildConfigField("String", key, "\"\"")
            }
            if (releaseStoreFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            // R8 shrink + obfuscate + optimize (Play requires obfuscation). Keep rules for anything
            // reflective live in proguard-rules.pro; wxdata/Firebase/OkHttp ship consumer rules.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // "standard" (default) ships Open-Meteo only: no wxdata AAR, no WxData key entry, no WxData
    // weather source. "wxdata" adds the AAR and its Settings options. Code that touches the AAR
    // lives in src/wxdata; src/standard has a no-op WxDataSupport with the same API.
    flavorDimensions += "weather"
    productFlavors {
        create("standard") {
            dimension = "weather"
            isDefault = true
            buildConfigField("boolean", "HAS_WXDATA", "false")
            buildConfigField("boolean", "HAS_NEST", "false")
            buildConfigField("boolean", "HAS_DRIVE", "false")
        }
        create("wxdata") {
            dimension = "weather"
            buildConfigField("boolean", "HAS_WXDATA", "true")
            // Google Nest thermostat tab, poller and Settings row are wxdata-only.
            buildConfigField("boolean", "HAS_NEST", "true")
            // Daily CSV upload of the history tables to Google Drive (DriveSync) - wxdata-only too.
            buildConfigField("boolean", "HAS_DRIVE", "true")
        }
    }

    testOptions {
        // OkHttp touches android.util.Log on the JVM; return defaults instead of throwing "not mocked".
        unitTests.isReturnDefaultValues = true
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Google Nest (SDM) and Google Drive default credentials for CredentialStore. Only the wxdata *debug* variant gets
// the local.properties values; every other variant (standard, and any release) gets empty strings,
// so no release bundle ever carries the client secret or the home's refresh token.
// trim(): java.util.Properties keeps trailing spaces, and a pasted secret with one fails token
// refresh with "invalid_client".
androidComponents {
    onVariants { variant ->
        val seedFromLocal = variant.flavorName == "wxdata" && variant.buildType == "debug"
        for (key in listOf(
            "NEST_PROJECT_ID", "NEST_CLIENT_ID", "NEST_CLIENT_SECRET", "NEST_REFRESH_TOKEN",
            "DRIVE_CLIENT_ID", "DRIVE_CLIENT_SECRET", "DRIVE_REFRESH_TOKEN"
        )) {
            val value = if (seedFromLocal) localProperties.getProperty(key)?.trim().orEmpty() else ""
            variant.buildConfigFields?.put(
                key,
                com.android.build.api.variant.BuildConfigField("String", "\"$value\"", null)
            )
        }
    }
}

// ./gradlew listFlavors - print product flavors and the build variants they produce.
tasks.register("listFlavors") {
    group = "help"
    description = "Lists the product flavors and build variants of the app module."
    // Resolve at configuration time into plain strings (configuration-cache safe).
    val flavorLines = android.productFlavors.map { f ->
        val extras = listOfNotNull(
            f.dimension?.let { "dimension=$it" },
            "default".takeIf { f.isDefault },
            f.applicationIdSuffix?.let { "applicationIdSuffix=$it" },
            f.versionNameSuffix?.let { "versionNameSuffix=$it" },
        )
        "  ${f.name}" + if (extras.isEmpty()) "" else "  (${extras.joinToString(", ")})"
    }
    val buildTypes = android.buildTypes.map { it.name }
    val variants = android.productFlavors.flatMap { f ->
        buildTypes.map { bt -> f.name + bt.replaceFirstChar { it.uppercase() } }
    }
    doLast {
        println("Flavors:")
        flavorLines.forEach { println(it) }
        println("Build variants:")
        variants.forEach { println("  $it") }
    }
}

// Include the version in output file names: HomeWx-6.10.31-standard-release.apk / .aab.
// archivesName covers the APK; the bundle is renamed after the bundle task since its name
// isn't consistently derived from archivesName across AGP versions.
val versionedName = "HomeWx-${android.defaultConfig.versionName}"
base.archivesName = versionedName

tasks.configureEach {
    val match = Regex("bundle(Standard|Wxdata)(Debug|Release)").matchEntire(name) ?: return@configureEach
    val flavor = match.groupValues[1].lowercase()
    val buildType = match.groupValues[2]
    doLast {
        val dir = layout.buildDirectory.dir("outputs/bundle/$flavor$buildType").get().asFile
        val target = File(dir, "$versionedName-$flavor-${buildType.lowercase()}.aab")
        dir.listFiles { f -> f.extension == "aab" && f.name != target.name }?.forEach { old ->
            target.delete()
            old.renameTo(target)
        }
    }
}

// Android Studio's "Generate Signed Bundle / APK" wizard copies its output (aab/apk,
// mapping.txt, native-debug-symbols.zip) to app/<flavor>/<buildType>/, outside build/.
// Remove those folders on clean too. Play keeps the R8 mapping uploaded inside the .aab.
tasks.named<Delete>("clean") {
    android.productFlavors.forEach { flavor ->
        android.buildTypes.forEach { buildType ->
            delete(layout.projectDirectory.dir("${flavor.name}/${buildType.name}"))
        }
    }
    doLast {
        android.productFlavors.forEach { flavor ->
            val dir = layout.projectDirectory.dir(flavor.name).asFile
            if (dir.isDirectory && dir.list()?.isEmpty() == true) dir.delete()
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-service:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.github.PhilJay:MPAndroidChart:v3.1.0")
    implementation("com.squareup.picasso:picasso:2.71828")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    // Play In-App Updates: only used to detect a newer Play Store version (AppUpdateChecker).
    implementation("com.google.android.play:app-update:2.1.0")

    // WxData (see wxdata-integration-notes.md) - a local .aar carries no dependency metadata of
    // its own, so every one of its own dependencies must be declared here explicitly too, even
    // the ones it marks "implementation" rather than "api".
    // 3.26.1031: initialize() now takes a host-built WxDataConfig (no provisioning, no baked-in
    // URLs); Retrofit/RxJava/GreenRobot were dropped in favour of Gson + CompletableFuture, so only
    // okhttp (above), logging-interceptor and gson are still needed. See
    // max-auto-android-wxdata/technotes/initialize.md.
    // Only the "wxdata" flavor carries the AAR and its dependencies.
    "wxdataImplementation"(files("libs/wxdata-3.26.1031.aar"))
    "wxdataImplementation"("com.squareup.okhttp3:logging-interceptor:5.5.0")
    "wxdataImplementation"("com.google.code.gson:gson:2.14.0")

    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-analytics")
    implementation("com.google.firebase:firebase-crashlytics")
    // Firebase Installations pulls in DataStore 1.1.7, whose libdatastore_shared_counter.so was
    // built with NDK r25c -> Play "may crash on 16 KB devices" warning. 1.3.0 ships it built
    // with NDK r27 and 16 KB aligned. Drop this once the Firebase BOM brings >= 1.3.0 itself.
    implementation("androidx.datastore:datastore-preferences:1.3.0")

    testImplementation("junit:junit:4.13.2")
    // android.jar's org.json is a stub in JVM unit tests; use the real implementation
    // (needed by NestApiClientLiveTest).
    testImplementation("org.json:json:20260814")

    // On-device (instrumented) tests, e.g. NestApiClientDeviceTest.
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
