plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// CI stamps the build number; Android refuses an update that is not a higher versionCode. Native builds start at 100000 so they
// are above every React Native build (those stay below it), which is what lets this app update the old one in place.
val buildNumber = (findProperty("buildNumber") as String?)?.toInt() ?: 1
// `-PbetaApp=true` builds the beta: its own app (own id, name and update feed), installed beside the release instead of replacing it.
val betaApp = findProperty("betaApp") == "true"

android {
    namespace = "com.evcalex.testcard.tv"
    compileSdk = 36

    defaultConfig {
        // The old React Native app's id, so installing this over it is an update that keeps its data (adopted on first launch).
        applicationId = if (betaApp) "com.evcalex.testcard.beta" else "com.evcalex.testcard"
        minSdk = 24
        targetSdk = 36
        versionCode = 100000 + buildNumber
        versionName = "0.2.$buildNumber" + if (betaApp) "-beta" else ""
        manifestPlaceholders["appLabel"] = if (betaApp) "Testcard Beta" else "Testcard"
        buildConfigField("boolean", "IS_BETA", "$betaApp")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The sync server; `-PsyncUrl=http://10.0.2.2:8787` points a build at a local `wrangler dev` from the emulator.
        // Which manifest entry the updater follows: `firetv`, the entry the old app followed.
        buildConfigField("String", "UPDATE_APK_KEY", "\"${findProperty("apkKey") ?: "firetv"}\"")
        buildConfigField("String", "SYNC_URL", "\"${findProperty("syncUrl") ?: "https://testcard-sync.evcalex.workers.dev"}\"")
        // Where the update manifest, the APKs and the TV guides are fetched from: our own domain, served by the same Worker.
        buildConfigField("String", "UPDATE_URL", "\"${findProperty("updateUrl") ?: "https://evicted.dev/app"}\"")
    }

    // Own signing key when the keystore file is given (the workflow decodes ANDROID_KEYSTORE_BASE64 into it). Otherwise the Expo debug
    // key the old app is signed with (public, so no secret): Android only installs an update signed by the same key.
    val keystore = System.getenv("ANDROID_KEYSTORE_FILE")
    signingConfigs {
        create("oldApp") {
            storeFile = file("expo-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (keystore != null) {
            create("release") {
                storeFile = file(keystore)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    lint {
        // Media3 marks much of its player API unstable; the app pins its version and uses it from Kotlin, where lint cannot see an OptIn.
        disable += "UnsafeOptInUsageError"
    }

    buildTypes {
        // The emulator is x86_64; debug carries both so it installs on either.
        debug { ndk { abiFilters += listOf("x86_64", "armeabi-v7a") } }
        release {
            // Every Fire stick runs 32-bit ARM, and it keeps the APK small.
            ndk { abiFilters += listOf(findProperty("releaseAbi") as String? ?: "armeabi-v7a") }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("oldApp")
        }
    }

    // The beta app has its own icon and banner (a BETA ribbon); release builds only.
    if (betaApp) sourceSets.getByName("release").res.srcDir("src/beta/res")

    compileOptions {
        // java.time (the Sports tab's kick-off times and zones) on Android 7, which has it only from Android 8.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { jvmToolchain(17) }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.maxHeapSize = "2g"; it.systemProperty("robolectric.logging.enabled", "false")
                // Where Robolectric fetches its Android jars from, when Maven Central is not reachable (a sandbox behind a shared address).
                System.getenv("ROBOLECTRIC_REPO")?.let { repo -> it.systemProperty("robolectric.dependency.repo.url", repo); it.systemProperty("robolectric.dependency.repo.id", "mirror") } }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

// The app's SQLite is the Android build, which loads its native library from the device. Unit tests run on the JVM (Robolectric), so the
// same library's desktop build supplies the file: pulled out of its jar for this machine and put on the tests' library path.
val sqliteNative = configurations.detachedConfiguration(dependencies.create(libs.sqlite.bundled.jvm.get().toString()))
val extractSqliteNative by tasks.registering(Sync::class) {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase().let { if (it == "amd64" || it == "x86_64") "x64" else "arm64" }
    val folder = (if (os.contains("mac")) "osx" else if (os.contains("win")) "windows" else "linux") + "_" + arch
    from({ sqliteNative.files.map { zipTree(it) } }) { include("natives/$folder/*"); eachFile { path = name } ; includeEmptyDirs = false }
    into(layout.buildDirectory.dir("sqlite-native"))
}
tasks.withType<Test>().configureEach {
    dependsOn(extractSqliteNative)
    systemProperty("java.library.path", layout.buildDirectory.dir("sqlite-native").get().asFile.path)
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.tv.material)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.zxing.core)
    // Installs the baseline profile (src/main/baseline-prof.txt) at first run so the code the launch and the lists use is compiled ahead of time.
    implementation(libs.androidx.profileinstaller)
    implementation(libs.coil.network.okhttp)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)

    // Screens and flows run on the JVM under Robolectric, with screenshots (app/src/test, docs/agents/ui-loop.md).
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    debugImplementation(libs.compose.ui.test.manifest)
}
