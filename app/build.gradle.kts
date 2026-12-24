import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.OutputFile
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.Test
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.roborazzi)
}

@CacheableTask
abstract class PackageLegalAssets : DefaultTask() {
  @get:InputFiles
  @get:PathSensitive(PathSensitivity.NAME_ONLY)
  abstract val documents: ConfigurableFileCollection

  @get:OutputDirectory
  abstract val outputDirectory: DirectoryProperty

  @TaskAction
  fun copyDocuments() {
    val destination = outputDirectory.get().asFile.apply { mkdirs() }
    documents.files.forEach { source -> source.copyTo(destination.resolve(source.name), overwrite = true) }
  }
}

val releaseStorePath = providers.environmentVariable("RELEASE_KEYSTORE_PATH")
  .orElse(providers.environmentVariable("KEYSTORE_PATH")).orNull
val releaseStorePassword = providers.environmentVariable("RELEASE_STORE_PASSWORD")
  .orElse(providers.environmentVariable("STORE_PASSWORD")).orNull
val releaseKeyPassword = providers.environmentVariable("RELEASE_KEY_PASSWORD")
  .orElse(providers.environmentVariable("KEY_PASSWORD")).orNull
val releaseKeyAlias = providers.environmentVariable("RELEASE_KEY_ALIAS").orElse("upload").get()
if (!releaseStorePath.isNullOrBlank()) {
  require(!releaseStorePassword.isNullOrBlank() && !releaseKeyPassword.isNullOrBlank()) {
    "Release signing requires both store and key passwords in environment variables."
  }
}

android {
  namespace = "com.example"
  ndkVersion = "28.2.13676358"
  externalNativeBuild {
    cmake {
      path = file("src/main/cpp/CMakeLists.txt")
      version = "3.22.1"
    }
  }
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.homeserver.thns"
    minSdk = 24
    targetSdk = 36
    versionCode = 18
    versionName = "1.11.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  signingConfigs {
    getByName("debug") {
      val stableDebugKeystore = System.getenv("DEBUG_KEYSTORE_PATH")
      if (!stableDebugKeystore.isNullOrBlank()) {
        storeFile = file(stableDebugKeystore)
        storePassword = System.getenv("DEBUG_KEYSTORE_PASSWORD")
        keyAlias = "homeserver"
        keyPassword = System.getenv("DEBUG_KEYSTORE_PASSWORD")
      }
    }
    if (!releaseStorePath.isNullOrBlank()) {
      create("release") {
        storeFile = file(releaseStorePath)
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
      }
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isDebuggable = false
      // The first optimized beta crashed on a device, including after a clean install.
      // Keep optimization off until that regression is diagnosed and covered on Android.
      isMinifyEnabled = false
      isShrinkResources = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      if (!releaseStorePath.isNullOrBlank()) signingConfig = signingConfigs.getByName("release")
    }
    debug {
      applicationIdSuffix = ".preview"
      versionNameSuffix = "-preview"
    }
    create("compact") {
      initWith(getByName("debug"))
      versionNameSuffix = "-smooth-preview"
      isDebuggable = false
      // The shrunk preview crashes on the user's device; retain complete code and resources.
      isMinifyEnabled = false
      isShrinkResources = false
      matchingFallbacks += listOf("release")
    }
    // Experimental smaller build. It installs beside the regular preview (own package id and
    // data) so a startup failure on a device cannot affect the installed app. Only tree shaking:
    // no obfuscation and no optimizer. Not verified on hardware; see docs/performance.md.
    create("lean") {
      initWith(getByName("compact"))
      applicationIdSuffix = ".lean"
      versionNameSuffix = "-lean-preview"
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "proguard-lean.pro")
      matchingFallbacks += listOf("compact", "release")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  // The app ships Indonesian and English only; library translations for other languages are dead weight.
  androidResources { localeFilters += listOf("en", "in", "id") }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  // Bouncy Castle tables for algorithms SSH does not use, and duplicate OSGi metadata.
  packaging { resources { excludes += listOf("org/bouncycastle/pqc/**", "META-INF/versions/*/OSGI-INF/**") } }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

androidComponents {
  onVariants { variant ->
    val legalAssets = tasks.register<PackageLegalAssets>("package${variant.name.replaceFirstChar { it.uppercase() }}LegalAssets") {
      documents.from(rootProject.files("PRIVACY.md", "SECURITY.md", "THIRD_PARTY_NOTICES.md"))
      if (rootProject.file("LICENSE").exists()) documents.from(rootProject.file("LICENSE"))
      outputDirectory.set(layout.buildDirectory.dir("generated/legalAssets/${variant.name}"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(legalAssets, PackageLegalAssets::outputDirectory)
  }
}

val testJavaToolchains = extensions.getByType<JavaToolchainService>()
tasks.withType<Test>().configureEach {
  // Shared GitHub runners can hit Maven Central's rate limit on large Android SDK jars.
  if (System.getenv("GITHUB_ACTIONS") == "true") {
    systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
  }
  // The job log is often all there is to diagnose a failure on a runner.
  testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
  javaLauncher.set(testJavaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
}

// The extended icon AAR has one independent Kotlin file per icon and no resources.
// Use the same small jar at compile time and runtime: missing icons must fail the
// build, not the first visit to a screen. No shrinking or rewriting app classes.
@CacheableTask
abstract class PackageIcons : DefaultTask() {
  @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY)
  abstract val archive: ConfigurableFileCollection
  @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val sources: ConfigurableFileCollection
  @get:OutputFile abstract val output: RegularFileProperty

  @TaskAction fun pack() {
    val reference = Regex("""\bIcons\.(AutoMirrored\.)?(Default|Filled|Outlined|Rounded|Sharp|TwoTone)\.(\w+)""")
    val icons = sources.files.flatMap { source ->
      reference.findAll(source.readText()).map { match ->
        val (mirrored, family, name) = match.destructured
        val prefix = if (mirrored.isEmpty()) "" else "automirrored/"
        val style = if (family == "Default") "filled" else family.lowercase()
        "androidx/compose/material/icons/$prefix$style/${name}Kt.class"
      }.toList()
    }.toSet()
    var copied = 0
    ZipFile(archive.singleFile).use { aar ->
      ZipInputStream(aar.getInputStream(aar.getEntry("classes.jar"))).use { input ->
        ZipOutputStream(output.get().asFile.outputStream().buffered()).use { out ->
          while (true) {
            val entry = input.nextEntry ?: break
            if (entry.isDirectory || (entry.name !in icons && !entry.name.startsWith("META-INF/"))) continue
            if (entry.name in icons) copied++
            out.putNextEntry(ZipEntry(entry.name).apply { time = 0L })
            input.copyTo(out)
            out.closeEntry()
          }
        }
      }
    }
    check(copied > 0) { "Extended icon packaging failed" }
  }
}

val iconArchive by configurations.creating {
  isCanBeConsumed = false
  isTransitive = false
  attributes {
    attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
    attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
  }
}
val packageIcons = tasks.register<PackageIcons>("packageIcons") {
  archive.from(iconArchive)
  sources.from(fileTree("src/main/java") { include("**/*.kt") })
  output.set(layout.buildDirectory.file("generated/icons/used-icons.jar"))
}
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.appcompat)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.biometric)
  implementation(libs.androidx.work.runtime.ktx)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  iconArchive("androidx.compose.material:material-icons-extended-android:1.7.8")
  implementation(files(packageIcons))
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  // implementation(libs.coil.compose)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.okhttp)
  implementation("com.github.mwiede:jsch:0.2.20")
  // JSch needs it for Ed25519 keys on Android, whose own providers lack them on most versions.
  implementation("org.bouncycastle:bcprov-jdk18on:1.81")
  // implementation(libs.play.services.location)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation("com.squareup.okhttp3:mockwebserver:4.10.0")
  testImplementation("org.apache.sshd:sshd-core:2.14.0")
  testImplementation("org.apache.sshd:sshd-sftp:2.14.0")
  testImplementation("net.i2p.crypto:eddsa:0.3.0") // lets the test server accept Ed25519 keys
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
}
