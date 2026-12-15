plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.kalasyan.recompa"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.kalasyan.recompa"
        minSdk = 26
        targetSdk = 35
        // CI numbers each build so Android and Obtainium see every build as an update.
        // Tagged releases (see release.yml) pass their version in RECOMPA_VERSION.
        val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
        val releaseVersion = System.getenv("RECOMPA_VERSION")
        versionCode = buildNumber ?: 1
        versionName = releaseVersion ?: if (buildNumber != null) "0.1.0-nightly.$buildNumber" else "0.1.0"

        buildConfigField(
            "String",
            "CATALOG_URL",
            "\"${providers.gradleProperty("recompa.catalogUrl").getOrElse("https://recompa.app/index.json")}\"",
        )
    }

    signingConfigs {
        getByName("debug") {
            // A fixed, public debug key: every CI build installs over the previous one.
            // Release builds will need their own private key.
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // The private release key only exists in CI, decoded from repository secrets.
        System.getenv("RECOMPA_KEYSTORE")?.let { keystore ->
            create("release") {
                storeFile = file(keystore)
                storePassword = System.getenv("RECOMPA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RECOMPA_KEY_ALIAS")
                keyPassword = System.getenv("RECOMPA_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // A preview build that installs beside the real app instead of over it.
            providers.gradleProperty("recompa.preview").orNull?.let {
                applicationIdSuffix = ".$it"
                versionNameSuffix = "-$it"
            }
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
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

    packaging {
        resources {
            // JavaSteam's libraries (OkHttp 5, Ktor, protobuf) bring duplicate JVM-only metadata.
            excludes += listOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/INDEX.LIST", "META-INF/DEPENDENCIES",
                "META-INF/io.netty.versions.properties", "META-INF/*.kotlin_module.bak")
        }
    }
}

// The release notes in docs/release-notes ride along in the APK, so the app can show what
// changed the first time it opens after an update, in its own language.
abstract class ReleaseNotesTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val notes: DirectoryProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        val target = output.get().asFile.resolve("release-notes")
        target.deleteRecursively()
        target.mkdirs()
        notes.get().asFile.listFiles { file -> file.extension == "md" }.orEmpty().forEach { it.copyTo(target.resolve(it.name)) }
    }
}

val releaseNotes = tasks.register<ReleaseNotesTask>("releaseNotesAssets") {
    notes.set(rootProject.layout.projectDirectory.dir("docs/release-notes"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(releaseNotes, ReleaseNotesTask::output)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.androidx.work.runtime)
    // QR codes for pairing with RomM, drawn on the device (MIT, see licenses/qrcodegen).
    implementation(libs.qrcodegen)
    // Steam sign-in, library and downloads with the player's own account (MIT, see licenses/javasteam).
    implementation(libs.javasteam)
    // Steam Guard types are protobuf enums; JavaSteam already brings this version at runtime.
    compileOnly(libs.protobuf.java)
    // JavaSteam's crypto (TCP to Steam's servers, depot chunks) needs a BouncyCastle provider (MIT, see licenses/javasteam).
    implementation(libs.bouncycastle)
    // Steam's depot chunks come LZMA- or Zstandard-compressed; JavaSteam leaves both libraries to the app
    // (XZ for Java: 0BSD; zstd-jni: BSD-2-Clause, with its Android native libraries).
    implementation(libs.xz)
    implementation(variantOf(libs.zstd) { artifactType("aar") })

    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
}
