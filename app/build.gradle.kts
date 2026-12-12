plugins {
    id("com.android.application")
}

// Build switch: -PmodernEntry=false removes the libxposed (API 101+) entry point,
// leaving only the legacy assets/xposed_init entry. Default: legacy only (verified working).
// Use -PmodernEntry=true to add the libxposed entry point.
val modernEntry: Boolean = providers.gradleProperty("modernEntry")
    .map { it.toBoolean() }
    .getOrElse(false)

android {
    namespace = "io.github.ibralyam.sbhider"
    compileSdk = 37

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "io.github.ibralyam.sbhider"
        minSdk = 27
        targetSdk = 37
        versionCode = 7
        versionName = "2.5.0"
        buildConfigField("String", "VARIANT", "\"vector\"")
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            if (!modernEntry) excludes += "META-INF/xposed/**"
        }
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    // Legacy Xposed API (entry: assets/xposed_init).
    compileOnly("de.robv.android.xposed:api:82")
    // Modern libxposed API (entry: META-INF/xposed/java_init.list). Provided by the framework at runtime.
    compileOnly("io.github.libxposed:api:102.0.0")
    compileOnly("androidx.annotation:annotation:1.5.0")
}
