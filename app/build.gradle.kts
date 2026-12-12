import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "io.github.asanaim.shunno"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = "io.github.asanaim.shunno"
        minSdk = 29
        targetSdk = 36
        versionCode = 24
        versionName = "1.1.13"
    }

    buildFeatures {
        buildConfig = true
    }

    // Release signing comes from environment variables or an untracked keystore.properties;
    // without them the release APK is built unsigned. See docs/DEPLOYMENT.md.
    val keystoreProps = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f ->
        Properties().apply { f.inputStream().use { load(it) } }
    }
    fun signingValue(key: String, env: String): String? = System.getenv(env) ?: keystoreProps?.getProperty(key)
    val storePath = signingValue("storeFile", "SHUNNO_KEYSTORE")
    signingConfigs {
        if (storePath != null) {
            create("release") {
                storeFile = file(storePath)
                storePassword = signingValue("storePassword", "SHUNNO_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "SHUNNO_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "SHUNNO_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            // No build machine or repository metadata in the APK.
            vcsInfo.include = false
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        // Same shrunk code and size as release, signed with the local debug key so testers can
        // install it without the release keystore. Separate app id: it installs beside release.
        create("preview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
            matchingFallbacks += listOf("release")
        }
    }

    packaging {
        dex.useLegacyPackaging = true
        resources.excludes += setOf("/META-INF/**", "kotlin/**", "DebugProbesKt.bin", "kotlin-tooling-metadata.json")
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        warningsAsErrors = false
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }

    testOptions { unitTests.isReturnDefaultValues = false }
}

kotlin { jvmToolchain(21) }

tasks.withType<Test>().configureEach {
    System.getProperty("shunno.lists")?.let { systemProperty("shunno.lists", it) }
    System.getProperty("shunno.live")?.let { systemProperty("shunno.live", it) }
    System.getProperty("shunno.urls")?.let { systemProperty("shunno.urls", it) }
    testLogging { showStandardStreams = true }
}

dependencies {
    // Deliberately minimal: the interface is the Windows HTML UI, rendered by the system WebView.
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // Real org.json for JVM tests (Android ships its own; this is not packaged).
    testImplementation(libs.org.json)
}
