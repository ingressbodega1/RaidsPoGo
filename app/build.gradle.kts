import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

val claveAlmacen = System.getenv("RAIDS_KEYSTORE_PATH")
val claveAlmacenExiste = claveAlmacen != null && file(claveAlmacen).exists()
val contrasenaAlmacen = System.getenv("RAIDS_KEYSTORE_PASSWORD")
val aliasClave = System.getenv("RAIDS_KEY_ALIAS")
val contrasenaClave = System.getenv("RAIDS_KEY_PASSWORD")
val firmaDisponible = claveAlmacenExiste &&
    !contrasenaAlmacen.isNullOrBlank() &&
    !aliasClave.isNullOrBlank() &&
    !contrasenaClave.isNullOrBlank()

android {
    namespace = "com.zeajeison.raidspogo"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.zeajeison.raidspogo"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (firmaDisponible) {
            create("release") {
                storeFile = file(claveAlmacen!!)
                storePassword = contrasenaAlmacen
                keyAlias = aliasClave
                keyPassword = contrasenaClave
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            if (firmaDisponible) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")

    // Firebase: versiones administradas por Firebase BoM.
    implementation(platform("com.google.firebase:firebase-bom:35.3.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-database")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
}
