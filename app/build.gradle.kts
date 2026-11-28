import java.util.Properties
import java.io.File
import java.io.ByteArrayOutputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "vibe.tube"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.vibetube"
        manifestPlaceholders["appLabel"] = "@string/app_name"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        androidResources {
            localeFilters += listOf("en", "vi")
        }
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        create("release") {
            val envFile = System.getenv("VIBE_KEYSTORE_FILE")
            if (keystoreProperties.containsKey("storeFile")) {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            } else if (!envFile.isNullOrBlank() && file(envFile).exists()) {
                storeFile = file(envFile)
                storePassword = System.getenv("VIBE_STORE_PASSWORD")
                keyAlias = System.getenv("VIBE_KEY_ALIAS")
                keyPassword = System.getenv("VIBE_KEY_PASSWORD")
            }
        }
    }

    val hasReleaseKey = signingConfigs.getByName("release").storeFile != null

    buildTypes {
        debug {
            if (providers.gradleProperty("vibetubeLocalTest").orNull == "true") {
                applicationIdSuffix = ".test"
                manifestPlaceholders["appLabel"] = "VibeTube Test"
            }
            isMinifyEnabled = false
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
        release {
            if (providers.gradleProperty("vibetubeLocalTest").orNull == "true") {
                applicationIdSuffix = ".test"
                manifestPlaceholders["appLabel"] = "VibeTube Test"
            }
            isDebuggable = false
            val fastLocalTest = providers.gradleProperty("vibetubeLocalTest").orNull == "true" &&
                providers.gradleProperty("vibetubeFastRelease").orNull == "true"
            optimization {
                enable = !fastLocalTest
            }
            proguardFiles("proguard-rules.pro")
            signingConfig = if (providers.gradleProperty("vibetubeLocalTest").orNull == "true") signingConfigs.getByName("debug") else if (hasReleaseKey) signingConfigs.getByName("release") else null
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "-opt-in=androidx.compose.animation.ExperimentalAnimationApi",
            "-opt-in=androidx.compose.animation.ExperimentalSharedTransitionApi",
            "-opt-in=androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi",
            "-opt-in=androidx.compose.ui.text.ExperimentalTextApi",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
        )
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose_compiler_config.conf"))
}

tasks.withType<Test>().configureEach {
    System.getenv("ROBOLECTRIC_DEPENDENCY_REPO_URL")?.let { systemProperty("robolectric.dependency.repo.url", it) }
    maxHeapSize = "2g"
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.5")
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.window.size)
    implementation(libs.androidx.compose.material3.navigation.suite)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.media3.datasource.cronet)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.ui)
    implementation(libs.okhttp)
    implementation(libs.okhttp.dnsoverhttps)
    implementation(libs.play.services.cronet)
    implementation(libs.quickjs.kt.android)
    implementation(libs.brotli)
    implementation(libs.coil.compose)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.coil.network.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation("com.google.truth:truth:1.4.5")
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
}

configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module("io.github.dokar3:quickjs-kt-android"))
            .using(module("io.github.dokar3:quickjs-kt-jvm:${libs.versions.quickjs.get()}"))
    }
}

// Local opt-in: install every successfully packaged APK on the connected Android device.
// Keep machine/device preferences in ignored local.properties, outside CI and release configuration.
abstract class AutoInstallApk : DefaultTask() {
    @get:org.gradle.api.tasks.InputFile
    abstract val apk: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    abstract val adb: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.Input
    abstract val serial: org.gradle.api.provider.Property<String>

    @get:javax.inject.Inject
    abstract val processes: org.gradle.process.ExecOperations

    @org.gradle.api.tasks.TaskAction
    fun install() {
        val listing = ByteArrayOutputStream()
        processes.exec {
            commandLine(adb.get().asFile.absolutePath, "devices")
            standardOutput = listing
        }
        val devices = listing.toString(Charsets.UTF_8).lineSequence()
            .map { it.trim().split(Regex("\\s+")) }
            .filter { it.size == 2 && it[1] == "device" }.map { it[0] }.toList()
        val target = serial.get().ifBlank { devices.singleOrNull().orEmpty() }
        if (target.isEmpty() || target !in devices) {
            logger.warn("Auto-install skipped: connect/authorize one Android device, or set vibetube.deviceSerial in local.properties.")
            return
        }
        logger.lifecycle("Installing ${apk.get().asFile.name} on $target")
        processes.exec {
            commandLine(adb.get().asFile.absolutePath, "-s", target, "install", "--no-streaming", "-r", apk.get().asFile.absolutePath)
        }
    }
}

val localBuildPreferences = Properties().apply {
    val localFile = rootProject.file("local.properties")
    if (localFile.exists()) localFile.inputStream().use { load(it) }
}
if (providers.gradleProperty("vibetubeAutoInstall").orElse(localBuildPreferences.getProperty("vibetube.autoInstall", "false")).get() == "true") {
    val adbPath = localBuildPreferences.getProperty("vibetube.adb") ?: File(
        localBuildPreferences.getProperty("sdk.dir"),
        "platform-tools/" + if (System.getProperty("os.name").startsWith("Windows")) "adb.exe" else "adb"
    ).absolutePath
    listOf("debug", "release").forEach { variant ->
        val suffix = variant.replaceFirstChar { it.uppercaseChar() }
        val install = tasks.register<AutoInstallApk>("autoInstall$suffix") {
            group = "install"
            description = "Build and install the $variant APK on the locally configured device."
            dependsOn("package$suffix")
            apk.set(layout.buildDirectory.file("outputs/apk/$variant/app-$variant.apk"))
            adb.set(rootProject.file(adbPath))
            serial.set(localBuildPreferences.getProperty("vibetube.deviceSerial", ""))
        }
        tasks.matching { it.name == "assemble$suffix" }.configureEach { dependsOn(install) }
    }
}
