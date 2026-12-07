// Android app. AGP 9 compiles Kotlin itself (built-in Kotlin), so only the Compose compiler plugin is applied.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.mortefer.faultline"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.mortefer.faultline"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

// Fault descriptions: errors/fault_codes_db.csv is the owner's local file (from the Ross-Tech wiki, all rights
// reserved, git-ignored). It is bundled into local builds when present; without it faults show without texts.
// Never publish an APK built with it.
abstract class CopyFaultDb : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val source: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val dir = File(out, "faults").apply { mkdirs() }
        source.files.filter { it.isFile }.forEach { it.copyTo(File(dir, it.name), overwrite = true) }
    }
}

val copyFaultDb =
    tasks.register<CopyFaultDb>("copyFaultDb") {
        source.from(rootProject.file("errors/fault_codes_db.csv"))
    }

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyFaultDb, CopyFaultDb::outputDir)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.core.ktx)
    debugImplementation(libs.compose.ui.tooling)
}
