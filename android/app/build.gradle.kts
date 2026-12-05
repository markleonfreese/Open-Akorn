import org.gradle.api.tasks.testing.Test
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val ownerDebugSigning = listOf(
    System.getenv("OPEN_AKORN_DEBUG_STORE_FILE"),
    System.getenv("OPEN_AKORN_DEBUG_STORE_PASSWORD"),
    System.getenv("OPEN_AKORN_DEBUG_KEY_ALIAS"),
    System.getenv("OPEN_AKORN_DEBUG_KEY_PASSWORD"),
)
val hasOwnerDebugSigning = ownerDebugSigning.any { !it.isNullOrBlank() }
if (hasOwnerDebugSigning && ownerDebugSigning.any { it.isNullOrBlank() }) {
    throw GradleException("Owner debug signing requires all four OPEN_AKORN_DEBUG_* environment variables.")
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.openakorn.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.openakorn.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 4
        versionName = "0.1.3"
        testInstrumentationRunner = "android.test.InstrumentationTestRunner"
    }

    if (hasOwnerDebugSigning) {
        signingConfigs {
            create("ownerDebug") {
                storeFile = file(ownerDebugSigning[0]!!)
                storePassword = ownerDebugSigning[1]
                keyAlias = ownerDebugSigning[2]
                keyPassword = ownerDebugSigning[3]
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (hasOwnerDebugSigning) signingConfig = signingConfigs.getByName("ownerDebug")
        }
    }

    sourceSets["main"].assets.srcDir(rootProject.projectDir.parentFile.resolve("protocol-fixtures"))

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    testOptions {
        unitTests.isReturnDefaultValues = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.withType<Test>().configureEach {
    systemProperty("openAkornRoot", rootProject.projectDir.parentFile.absolutePath)
}
