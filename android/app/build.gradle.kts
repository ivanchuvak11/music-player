import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.musicplayer.android"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.musicplayer.android"
        minSdk = 26
        targetSdk = 34
        versionCode = 18
        versionName = "1.1.4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        resourceConfigurations += listOf("uk", "en")
    }

    val keystoreProps = Properties().apply {
        val propsFile = rootProject.file("keystore.properties")
        if (propsFile.isFile) {
            propsFile.inputStream().use { load(it) }
        }
    }
    fun resolveSigningProp(name: String): String? =
        System.getenv(name)?.takeIf { it.isNotBlank() }
            ?: (project.findProperty(name) as? String)?.takeIf { it.isNotBlank() }
            ?: keystoreProps.getProperty(name)?.takeIf { it.isNotBlank() }

    val releaseStoreFilePath = resolveSigningProp("RELEASE_STORE_FILE")
    val hasReleaseSigning = !releaseStoreFilePath.isNullOrBlank() && file(releaseStoreFilePath).exists()
    val allowDebugReleaseSigning = project.hasProperty("allowDebugReleaseSigning")

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = file(releaseStoreFilePath!!)
                storePassword = resolveSigningProp("RELEASE_STORE_PASSWORD") ?: ""
                keyAlias = resolveSigningProp("RELEASE_KEY_ALIAS") ?: ""
                keyPassword = resolveSigningProp("RELEASE_KEY_PASSWORD") ?: ""
            } else if (allowDebugReleaseSigning) {
                val debugKeystore = getByName("debug")
                storeFile = debugKeystore.storeFile
                storePassword = debugKeystore.storePassword
                keyAlias = debugKeystore.keyAlias
                keyPassword = debugKeystore.keyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning || allowDebugReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all { test ->
            if (project.findProperty("offlineTests")?.toString()?.toBoolean() == true) {
                test.exclude("**/YouTubeExtractorServiceTest.class")
            }
            test.systemProperty("liveSoundCloudAudit", System.getProperty("liveSoundCloudAudit") ?: "false")
            test.testLogging {
                showStandardStreams = true
            }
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
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.11"
    }
    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/*.version",
                "/META-INF/*.kotlin_module",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json"
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    // Jetpack Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    debugImplementation(libs.androidx.ui.tooling)
    implementation(libs.coil.compose)

    // Media3 Audio Engine
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.media3.datasource)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // Network & Retrofit
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)

    // Room (Local storage / cache metadata)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Security & Encrypted SharedPreferences
    implementation(libs.androidx.security.crypto)

    // Unit Testing
    testImplementation(libs.junit)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.okhttp.mockwebserver)

    // NewPipeExtractor for direct client-side YouTube stream resolution
    implementation(libs.newpipe.extractor)
}

gradle.taskGraph.whenReady {
    val wantsReleasePackage = allTasks.any { task ->
        task.project == project && task.name in setOf("assembleRelease", "bundleRelease", "packageRelease")
    }
    val storePath = System.getenv("RELEASE_STORE_FILE") ?: (project.findProperty("RELEASE_STORE_FILE") as? String)
    val configured = !storePath.isNullOrBlank() && file(storePath).exists()
    if (wantsReleasePackage && !configured && !project.hasProperty("allowDebugReleaseSigning")) {
        throw GradleException("Release keystore is not configured. Set RELEASE_STORE_FILE, RELEASE_STORE_PASSWORD, RELEASE_KEY_ALIAS, RELEASE_KEY_PASSWORD.")
    }
}
