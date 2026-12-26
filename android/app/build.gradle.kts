import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.sqldelight)
}

val sharedDir = rootProject.projectDir.resolve("../shared")

val syncSharedSchema = tasks.register<Sync>("syncSharedSchema") {
    from(sharedDir.resolve("db")) {
        include("*.sql")
        rename { name -> "${name.substringBefore("_").toInt() - 1}.sqm" }
    }
    into(layout.buildDirectory.dir("generated/sharedSchema/com/ruru/rubato/db"))
}

// shared/licenses 的授權檔打包進 App 的 assets/licenses，S17 授權頁讀它（D-08）
val syncLicenses = tasks.register<Sync>("syncLicenses") {
    from(sharedDir.resolve("licenses"))
    into(layout.buildDirectory.dir("generated/licenseAssets/licenses"))
}

val syncSounds = tasks.register<Sync>("syncSounds") {
    from(sharedDir.resolve("sounds"))
    into(layout.buildDirectory.dir("generated/soundAssets/sounds"))
}

android {
    namespace = "com.ruru.rubato"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.ruru.rubato"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // 上傳金鑰放 repo 外，路徑與密碼寫在本機 android/keystore.properties（不進 git，產生方式見 tools/scripts/create-upload-key.ps1）
    val keystoreFile = rootProject.file("keystore.properties")
    signingConfigs {
        if (keystoreFile.exists()) {
            val props = Properties().apply { keystoreFile.inputStream().use { load(it) } }
            create("upload") {
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 還沒有上傳金鑰時退回 debug 金鑰簽，只供本機與 CI 測 R8 版本，不能上架
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/licenseAssets").get().asFile)
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/soundAssets").get().asFile)
    sourceSets["androidTest"].assets.srcDir(rootProject.projectDir.resolve("../ios/Packages/RubatoAudio/Tests/RubatoAudioTests/Fixtures"))
}

// lint（release 的 lintVital 一系列）也會讀這些 assets 目錄，要等授權檔、音效同步完
tasks.matching {
    (it.name.startsWith("merge") && it.name.endsWith("Assets")) || it.name.contains("lint", ignoreCase = true)
}.configureEach {
    dependsOn(syncLicenses, syncSounds)
}

sqldelight {
    databases {
        create("RubatoDatabase") {
            packageName.set("com.ruru.rubato.db")
            deriveSchemaFromMigrations.set(true)
            srcDirs.setFrom(
                "src/main/sqldelight",
                layout.buildDirectory.dir("generated/sharedSchema"),
            )
        }
    }
}

tasks.matching { it.name.startsWith("generate") && it.name.contains("RubatoDatabase") }.configureEach {
    dependsOn(syncSharedSchema)
}
tasks.matching { it.name.startsWith("verify") && it.name.contains("RubatoDatabase") }.configureEach {
    dependsOn(syncSharedSchema)
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    // App 內切換語言（D-27）
    implementation(libs.appcompat)
    // Basic Pitch、YAMNet 的執行環境（D-42）
    implementation(libs.litert)
    implementation(libs.sqldelight.android)

    testImplementation(libs.junit)
    testImplementation(libs.sqldelight.jvm)
    testImplementation(libs.kotlinx.serialization.json)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
