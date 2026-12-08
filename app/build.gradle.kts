import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/**
 * The build number is the number of commits on the branch, so a build made locally and
 * one made by CI from the same commit agree, and every new commit counts as newer.
 * The in-app updater compares it with the "build-N" tag of the latest GitHub release.
 */
val buildNumber: Int = run {
    System.getenv("BUILD_NUMBER")?.toIntOrNull() ?: try {
        val p = ProcessBuilder("git", "rev-list", "--count", "HEAD")
            .directory(rootDir).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText().trim().toInt().also { p.waitFor() }
    } catch (e: Exception) {
        1
    }
}

android {
    namespace = "com.theprobyte.arrowgame"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.theprobyte.arrowgame"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "1.$buildNumber"
    }

    // A shared, non-secret key so that APKs built locally and in CI can be
    // installed over each other. Use a private key for any store release.
    signingConfigs {
        create("sideload") {
            storeFile = file("arrowgame-sideload.keystore")
            storePassword = "android"
            keyAlias = "arrowgame"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("sideload")
        }
        debug {
            signingConfig = signingConfigs.getByName("sideload")
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
}

// Pass -Pshots=<dir> to save UI screenshots from the Robolectric playthrough test.
tasks.withType<Test>().configureEach {
    (project.findProperty("shots") as String?)?.let { systemProperty("arrowgame.shots", it) }
    (project.findProperty("audio") as String?)?.let { systemProperty("arrowgame.audio", it) }
    testLogging { events("passed", "failed"); showStandardStreams = true }
}
