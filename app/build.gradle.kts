plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.app.leelo"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        applicationId = "com.app.leelo"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "1.7"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures{
        viewBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.activity)
    implementation(libs.constraintlayout)
    implementation(libs.browser)

    // ML Kit Translation (traduccion 100% offline en el dispositivo)
    implementation("com.google.mlkit:translate:17.0.3")


    // Room database
    implementation("androidx.room:room-runtime:2.6.1")
    annotationProcessor("androidx.room:room-compiler:2.6.1")
    
    // Jsoup for HTML parsing
    implementation("org.jsoup:jsoup:1.17.2")

    // pdf library
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    
    testImplementation(libs.junit)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
}
