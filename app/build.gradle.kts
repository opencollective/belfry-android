plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
}

// Push (FCM): only with app/google-services.json (CI and release.yml write it from the
// GOOGLE_SERVICES_JSON secret when it is set). Without it the app builds and runs with push off.
val hasGoogleServices = file("google-services.json").exists()
if (hasGoogleServices) apply(plugin = "com.google.gms.google-services")

android {
    namespace = "sh.belfry.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "sh.belfry.app"
        minSdk = 26
        targetSdk = 35
        // a release build (release.yml) passes the tag's version and a growing code
        versionCode = System.getenv("BELFRY_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("BELFRY_VERSION_NAME") ?: "0.1.0"
        buildConfigField("boolean", "PUSH", hasGoogleServices.toString())
        // Event applications for their hosts (Session.hostApplications): off in every build people get until this app can also
        // answer there (step 3; the lead, 2026-12-23). ci.yml and release.yml check it is off.
        buildConfigField("boolean", "HOST_APPLICATIONS", "false")
        // the test app beside the real one (build type `panes`): on there only
        buildConfigField("boolean", "TEST_APP", "false")
        // tools/town-speed only: made-up messages by the thousand and times in the log. Never set for a build people get.
        buildConfigField("boolean", "MEASURE", (System.getenv("BELFRY_MEASURE") == "1").toString())
    }

    // Release signing: only when the keystore is given (release.yml decodes the
    // ANDROID_KEYSTORE_BASE64 secret to a file). Without it a release build is unsigned.
    val keystore = System.getenv("ANDROID_KEYSTORE_PATH")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = keystore
                storeType = "pkcs12"
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: "belfry"
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD") ?: System.getenv("ANDROID_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        debug { buildConfigField("boolean", "HOST_APPLICATIONS", "true") }
        release {
            // Not minified yet: nothing minified has run on a phone. Try the `minified` build below
            // on a device first (CI artifact belfry-minified-apk), then turn these on here.
            isMinifyEnabled = false
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
        }
        // The release build as R8 would ship it (code shrunk and optimised, unused resources
        // dropped, keep rules in proguard-rules.pro), signed with the debug key so it installs
        // next to nothing else: built by CI on every push so the rules never rot.
        create("minified") {
            initWith(getByName("release"))
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
        // "Belfry panes": the new design to try beside the installed app (its own id, name, data and sign-in; the lead,
        // 2026-12-25). It takes no links, gets no push, never updates itself or the real app, and tells no belfry what was read.
        create("panes") {
            initWith(getByName("release"))
            applicationIdSuffix = ".panes"
            versionNameSuffix = "-panes"
            buildConfigField("boolean", "PUSH", "false")
            buildConfigField("boolean", "TEST_APP", "true")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = false
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                it.maxHeapSize = "2g"
                // each test class in its own JVM: something left busy by one class (the
                // AppNotIdleException that froze every later test until the job's 45 minutes ran
                // out, CI 2026-11-18 / 19) can then fail that class alone, never the rest
                it.forkEvery = 1
                // Xavier, 2026-11-24: no full screenshot suite. The classes that only take pictures
                // (*ShotsTest) run only when asked: -Pshots (CI's manual run with a test filter)
                if (!project.hasProperty("shots")) it.exclude("**/*ShotsTest*")
                it.testLogging {
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                    events("failed")
                }
            }
        }
    }
}

// Firebase knows the real app's id only: the test app has no push
tasks.matching { it.name == "processPanesGoogleServices" }.configureEach { enabled = false }

// The core's model is immutable data (a new snapshot per change): tell the Compose compiler, so
// a row whose data is equal is skipped even when its objects were made again.
composeCompiler {
    stabilityConfigurationFile.set(layout.projectDirectory.file("compose-stability.conf"))
}

dependencies {
    implementation(project(":core"))
    implementation("fr.acinq.secp256k1:secp256k1-kmp-jni-android:0.16.0")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.browser:browser:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.google.zxing:core:3.5.3")
    // the invitation scanner: CameraX gives the frames, ZXing (above) reads them. No Play services.
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    // push: messaging only (no Analytics)
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-messaging")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.39.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.39.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.39.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testRuntimeOnly("fr.acinq.secp256k1:secp256k1-kmp-jni-jvm:0.16.0")
}
