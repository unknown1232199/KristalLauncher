plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ciBuildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
val ciSigningConfigured = listOf(
    "KRISTAL_KEYSTORE_FILE",
    "KRISTAL_KEYSTORE_PASSWORD",
    "KRISTAL_KEY_ALIAS",
    "KRISTAL_KEY_PASSWORD"
).all { !System.getenv(it).isNullOrBlank() }

android {
    namespace = "kwz.love2d.launcher"
    compileSdk = 36
    ndkVersion = "26.3.11579264"

    defaultConfig {
        applicationId = "kwz.love2d.launcher"
        minSdk = 24
        targetSdk = 34
        versionCode = 72 + ciBuildNumber
        versionName = "0.19.$ciBuildNumber"

        buildConfigField("String", "GITHUB_REPOSITORY_URL", "\"https://github.com/unknown1232199/KristalLauncher\"")
        buildConfigField("String", "GITHUB_API_URL", "\"https://api.github.com/repos/unknown1232199/KristalLauncher\"")
        buildConfigField("String", "PATCH_CATALOG_URL", "\"https://raw.githubusercontent.com/unknown1232199/KristalLauncher/main/patches/catalog.json\"")
        buildConfigField("String", "TRANSLATION_CATALOG_URL", "\"https://raw.githubusercontent.com/unknown1232199/KristalLauncher/main/translations/catalog.json?v=0.20\"")
        buildConfigField("String", "KRISTAL_RELEASES_API_URL", "\"https://api.github.com/repos/KristalTeam/Kristal/releases?per_page=100\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters.add("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static", "-DCMAKE_BUILD_TYPE=Release")
            }
        }
    }

    signingConfigs {
        if (ciSigningConfigured) {
            create("ciRelease") {
                storeFile = file(System.getenv("KRISTAL_KEYSTORE_FILE")!!)
                storePassword = System.getenv("KRISTAL_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KRISTAL_KEY_ALIAS")
                keyPassword = System.getenv("KRISTAL_KEY_PASSWORD")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    sourceSets {
        getByName("main") {
            java.srcDir("src/main/cpp/gmrunner/third_party/SDL2/android-project/app/src/main/java")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    buildTypes {
        release {
            signingConfig = if (ciSigningConfigured) {
                signingConfigs.getByName("ciRelease")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
        viewBinding = true
    }
    androidResources {
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~:!gamepad_patch"
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    implementation("org.apache.commons:commons-compress:1.28.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
}
