import java.security.MessageDigest

plugins {
    alias(libs.plugins.ksp)
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Compare source contents rather than timestamps or the version label alone.
val updateSourceFiles = rootProject.fileTree(rootDir) {
    include("app/src/main/**", "app/src/debug/**", "app/src/release/**", "app/keepRules/**")
    include("app/build.gradle.kts", "build.gradle.kts", "settings.gradle.kts", "gradle.properties")
    include("gradle/libs.versions.toml", "gradle/wrapper/gradle-wrapper.properties")
}.files.sortedBy { it.relativeTo(rootDir).invariantSeparatorsPath }
val updateSourceManifest = updateSourceFiles.joinToString("") { file ->
    val path = file.relativeTo(rootDir).invariantSeparatorsPath
    val original = file.readBytes()
    val bytes = if (file.extension in setOf("kt", "kts", "xml", "json", "properties", "toml", "txt", "csv", "cpp", "h", "c", "keep"))
        original.toString(Charsets.UTF_8).replace("\r\n", "\n").toByteArray(Charsets.UTF_8) else original
    val hash = MessageDigest.getInstance("SHA-1").apply {
        update("blob ${bytes.size}\u0000".toByteArray(Charsets.UTF_8))
    }.digest(bytes).joinToString("") { "%02x".format(it) }
    "$path:$hash\n"
}
val updateSourceHash = MessageDigest.getInstance("SHA-256")
    .digest(updateSourceManifest.toByteArray()).joinToString("") { "%02x".format(it) }

android {
    namespace = "com.adk.audio"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.adk.audio"
        minSdk = 28
        targetSdk = 37
        versionCode = 7
        versionName = "0.1.3"
        buildConfigField("String", "BUILD_NUMBER", "\"ADKAudio.20270102.0.1.3.7\"")
        buildConfigField("String", "SOURCE_HASH", "\"$updateSourceHash\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    bundle { language { enableSplit = false } }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

ksp {
    arg("room.schemaLocation", file("schemas").absolutePath)
}

dependencies {
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore)
    testImplementation(libs.json.test)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
