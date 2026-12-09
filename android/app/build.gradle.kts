import java.util.Properties

plugins {
    id("com.google.devtools.ksp")
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Only the location of the owner's private properties file is supplied to Gradle.
val uploadSecrets = providers.environmentVariable("JOURNAL_UPLOAD_PROPERTIES").orNull?.let { path ->
    val secretsFile = File(path)
    require(secretsFile.isAbsolute && secretsFile.isFile) {
        "JOURNAL_UPLOAD_PROPERTIES must point to a readable private properties file."
    }
    Properties().apply { secretsFile.reader(Charsets.UTF_8).use { load(it) } }
}

fun Properties.requiredUploadValue(key: String): String =
    requireNotNull(getProperty(key)?.takeIf { it.isNotBlank() }) { "Missing signing property: $key" }

android {
    namespace = "journal.training"
    compileSdk = 37

    defaultConfig {
        applicationId = "journal.training"
        minSdk = 26
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = providers.gradleProperty("journalVersionCode").get().toInt().also {
            require(it in 1..2_100_000_000) { "journalVersionCode is outside the Google Play range." }
        }
        versionName = providers.gradleProperty("journalVersionName").get().also { require(it.isNotBlank()) }
    }

    if (uploadSecrets != null) {
        val credentials = checkNotNull(uploadSecrets)
        val upload = signingConfigs.create("playUpload") {
            storeFile = File(credentials.requiredUploadValue("storeFile")).also {
                require(it.isAbsolute && it.isFile) { "storeFile must point to the upload keystore." }
            }
            storePassword = credentials.requiredUploadValue("storePassword")
            keyAlias = credentials.requiredUploadValue("keyAlias")
            keyPassword = credentials.requiredUploadValue("keyPassword")
        }
        buildTypes.getByName("release").signingConfig = upload
    }

    sourceSets["androidTest"].assets.srcDir("schemas")

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    ksp("androidx.room:room-compiler:2.8.4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.room:room-runtime:2.8.4")
}

tasks.register("journalDataCheck") {
    group = "verification"
    description = "Проверяет данные журнала, импорт и связанные сценарии интерфейса на Android-устройстве."
    dependsOn("connectedDebugAndroidTest")
}
