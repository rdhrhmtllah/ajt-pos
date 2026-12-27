import java.util.Properties

plugins {
    id("com.android.application") version "8.13.0"
    id("org.jetbrains.kotlin.android") version "2.2.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
    id("com.google.devtools.ksp") version "2.2.21-2.0.4"
}

android {
    namespace = "id.ajtelektronik.pos"
    compileSdk = 36
    testOptions { unitTests.isIncludeAndroidResources = true }

    defaultConfig {
        applicationId = "id.ajtelektronik.pos"
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 28
        versionName = "0.9.0"
        manifestPlaceholders["appLabel"] = "@string/app_name"
    }

    // Kunci pendaftaran otomatis ke server pusat (enroll.properties: key=...). Tidak di-commit; tanpa berkas ini HP memakai kode pairing.
    val enrollFile = rootProject.file("enroll.properties")
    val enroll = Properties().apply { if (enrollFile.exists()) enrollFile.inputStream().use(::load) }
    // Build uji (mis. -PujiServer=https://… -PujiKeyFile=…): aplikasi terpisah (id .uji) yang memakai server uji,
    // sehingga data aplikasi toko di HP yang sama tidak tersentuh. Rilis selalu ke server produksi.
    val ujiServer = (findProperty("ujiServer") as String?)?.trim().orEmpty()
    val ujiKey = (findProperty("ujiKeyFile") as String?)?.let { file(it).readText().trim() }.orEmpty()
    gradle.taskGraph.whenReady {
        require(ujiServer.isBlank() || allTasks.none { it.name.contains("Release") }) { "Build rilis selalu ke server produksi; jangan pakai -PujiServer." }
    }
    defaultConfig.buildConfigField("String", "ENROLL_KEY", "\"" + ujiKey.ifBlank { enroll.getProperty("key", "").trim() } + "\"")
    defaultConfig.buildConfigField("String", "SERVER_URL", "\"" + ujiServer.ifBlank { "https://pos.ajt.my.id" } + "\"")
    buildFeatures { buildConfig = true }

    val keystoreFile = rootProject.file("keystore.properties")
    val keystore = Properties().apply { if (keystoreFile.exists()) keystoreFile.inputStream().use(::load) }
    signingConfigs {
        if (keystore.isNotEmpty()) create("release") {
            storeFile = file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug {
            if (ujiServer.isNotBlank()) {
                applicationIdSuffix = ".uji"
                manifestPlaceholders["appLabel"] = "AJT POS Uji"
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    sourceSets["androidTest"].assets.srcDir("$projectDir/schemas")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.room:room-runtime:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
    // Pratinjau warna/tampilan di JVM (PaletteScreenshotTest), tanpa HP atau emulator.
    testImplementation(platform("androidx.compose:compose-bom:2024.10.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.18.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
