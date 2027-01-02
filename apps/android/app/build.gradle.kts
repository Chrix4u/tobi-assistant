import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.lightworldtech.tobiassistant"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.lightworldtech.tobiassistant"
        minSdk = 24
        targetSdk = 34
        versionCode = 7
        versionName = "0.3.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
    }

    // Release signing is configured through an optional keystore.properties file
    // (never committed) or TOBI_* environment variables. See docs/BUILD-INSTRUCTIONS.md.
    val keystorePropsFile = rootProject.file("keystore.properties")
    val keystoreProps = Properties()
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { keystoreProps.load(it) }
    } else {
        // Fallback to environment variables (used by CI)
        System.getenv("TOBI_KEYSTORE_FILE")?.let { keystoreProps["storeFile"] = it }
        System.getenv("TOBI_KEYSTORE_PASSWORD")?.let { keystoreProps["storePassword"] = it }
        System.getenv("TOBI_KEY_PASSWORD")?.let { keystoreProps["keyPassword"] = it }
        System.getenv("TOBI_KEY_ALIAS")?.let { keystoreProps["keyAlias"] = it }
    }

    signingConfigs {
        create("release") {
            if (keystoreProps["storeFile"] != null) {
                storeFile = file(keystoreProps["storeFile"] as String)
                storePassword = keystoreProps["storePassword"] as String
                keyAlias = keystoreProps["keyAlias"] as String
                keyPassword = (keystoreProps["keyPassword"] ?: keystoreProps["storePassword"]) as String
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (keystoreProps["storeFile"] != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
    sourceSets.getByName("main") {
        assets.srcDir(layout.buildDirectory.dir("generated/tobi-liblouis/assets"))
        jniLibs.srcDir(layout.buildDirectory.dir("generated/tobi-liblouis/jniLibs"))
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    // TA-001A P2-15: lint runs in CI with accessibility checks enforced.
    lint {
        abortOnError = true
        checkReleaseBuilds = true
        // Accessibility issues (missing content descriptions, touch-target
        // size, focusability) fail the release build.
        fatal += listOf("ContentDescription", "ClickableViewAccessibility", "LabelFor")
        warningsAsErrors = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")

    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    // Offline OCR (bundled on-device model)
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // PDF text extraction (Apache-licensed PDFBox port, offline)
    implementation("com.tom_roush:pdfbox-android:1.8.10.3")

    // TA-001A P2-16 remediation: pdfbox-android 1.8.10.3 pins Bouncy Castle 1.68,
    // which the enforced advisory audit (scripts/audit_android_deps.py) rejects —
    // 2 critical (GHSA-9pwp-9qqc-pr26, GHSA-574f-3g2m-x479), 2 high
    // (GHSA-qp49-qgx5-5m26, GHSA-cggx-vw4r-j93f) and 7 medium advisories.
    // The same artifacts are forced to the patched 1.87 release. Compatibility
    // was verified statically: every org.bouncycastle class/method reachable
    // from Tobi's import path resolves in 1.87; the only incompatible
    // references sit in pdfbox's public-key decryption path, which throws
    // (missing keystore) before reaching them — with 1.68 as well — and the
    // importer reports those documents as unreadable. See docs/TEST-RESULTS.md.
    constraints {
        implementation("org.bouncycastle:bcprov-jdk15to18:1.87")
        implementation("org.bouncycastle:bcpkix-jdk15to18:1.87")
        implementation("org.bouncycastle:bcutil-jdk15to18:1.87")
    }

    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")

    // Room persistence
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // CameraX for Scan and Read
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    // P0-03: a REAL org.json for JVM tests so the layout-JSON codec
    // (PageLayoutJson.encodeHybrid) is unit-testable — the android.jar stub
    // no-ops JSONObject when returnDefaultValues is on.
    testImplementation("org.json:json:20240303")
}

// Do not silently ship an APK without the approved native translation module.
val verifyPreparedLiblouis by tasks.registering {
    doLast {
        val root = layout.buildDirectory.dir("generated/tobi-liblouis").get().asFile
        val needed = listOf("assets/liblouis/tables/en-ueb-g1.ctb", "assets/liblouis/tables/en-ueb-g2.ctb",
            "assets/liblouis/licenses/COPYING.LESSER", "assets/liblouis/licenses/LIBLOUIS-NOTICE.txt",
            "assets/liblouis/licenses/liblouis-3.40.0.tar.gz.bin") +
            listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64").flatMap { abi ->
                listOf("jniLibs/$abi/liblouis.so", "jniLibs/$abi/libtobi_louis_jni.so")
            }
        check(needed.all { root.resolve(it).isFile }) {
            "Prepare pinned Liblouis native libraries/assets first: see docs/LIBLOUIS-DISTRIBUTION.md"
        }
    }
}
tasks.named("preBuild").configure { dependsOn(verifyPreparedLiblouis) }
