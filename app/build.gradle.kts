plugins {
    id("com.android.application")
}

// Build switch: -PmodernEntry=false removes the libxposed (API 101+) entry point,
// leaving only the legacy assets/xposed_init entry. Default: both entry points.
val modernEntry: Boolean = providers.gradleProperty("modernEntry")
    .map { it.toBoolean() }
    .getOrElse(true)

android {
    namespace = "io.github.ibralyam.sbhider"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.ibralyam.sbhider"
        minSdk = 27
        targetSdk = 37
        versionCode = 2
        versionName = "2.0.0"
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
