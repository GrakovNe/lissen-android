import com.project.starter.easylauncher.plugin.EasyLauncherExtension
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  
  alias(libs.plugins.hilt.android)
  id("org.jmailen.kotlinter") version "6.0.0"
  id("com.google.devtools.ksp")
  id("kotlin-parcelize")
}

// easylauncher is applied here (rather than via the plugins DSL) so it shares a classloader
// with the webp-imageio reader declared in the root buildscript, letting it read the .webp
// launcher icons from the command line. Because it is not on the plugins DSL, it is
// configured through the typed extension instead of generated accessors.
apply(plugin = "com.starter.easylauncher")

configure<EasyLauncherExtension> {
  buildTypes.register("debug") {
    filters(
      chromeLike(
        mapOf(
          "label" to "DEBUG",
          "ribbonColor" to "#FF6F3F",
          "labelColor" to "#FFFFFF",
          "labelPadding" to 15,
        ),
      ),
    )
  }
}

kotlinter {
  reporters = arrayOf("checkstyle", "plain")
  ignoreFormatFailures = false
  ignoreLintFailures = false
}

val localProperties = Properties().apply {
  rootProject.file("local.properties").takeIf { it.exists() }?.let { file -> file.inputStream().use { load(it) } }
}

tasks.named("check") {
  dependsOn("lintKotlin")
}

// Hilt runs through javac; Moshi already runs through KSP and must not also be loaded as a
// javac annotation processor. Remove this filter once the processor classpath no longer mixes them.
tasks.withType<JavaCompile>().configureEach {
  if (name.startsWith("hiltJavaCompile")) {
    doFirst {
      val original = options.annotationProcessorPath ?: return@doFirst
      options.annotationProcessorPath = original.filter { !it.name.contains("moshi-kotlin-codegen") }
    }
  }
}

configurations.all {
  // Keep the Kotlin toolchain libraries aligned when Compose Multiplatform dependencies request
  // older transitive versions. Re-check these pins when the Compose dependency graph is upgraded.
  resolutionStrategy.force("org.jetbrains.kotlin:kotlin-metadata-jvm:2.5.0")
  resolutionStrategy.force("org.jetbrains.kotlinx:kotlinx-serialization-core:1.13.0")
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}

android {
  namespace = "org.grakovne.lissen"
  compileSdk = 37
  // Compose 1.13.1 (composeBom 2026.12.00) requires compileSdk 37.1 or later.
  compileSdkMinor = 1

  // Bundle the exported Room schemas into the androidTest APK so MigrationTestHelper can load them.
  sourceSets {
    getByName("androidTest") {
      assets.directories.add("$projectDir/schemas")
    }
  }

  lint {
    disable.add("MissingTranslation")
    disable.add("MissingQuantity")
  }
  
  defaultConfig {
    applicationId = "org.grakovne.lissen"
    minSdk = 28
    targetSdk = 37
    versionCode = 11402
    versionName = "1.14.2-release"
    
    testInstrumentationRunner = "org.grakovne.lissen.HiltTestRunner"
    
    if (project.hasProperty("RELEASE_STORE_FILE")) {
      signingConfigs {
        create("release") {
          storeFile = file(project.property("RELEASE_STORE_FILE")!!)
          storePassword = project.property("RELEASE_STORE_PASSWORD") as String?
          keyAlias = project.property("RELEASE_KEY_ALIAS") as String?
          keyPassword = project.property("RELEASE_KEY_PASSWORD") as String?
          enableV1Signing = true
          enableV2Signing = true
        }
      }
    }
  }
  
  
  buildTypes {
    release {
      if (project.hasProperty("RELEASE_STORE_FILE")) {
        signingConfig = signingConfigs.getByName("release")
      }
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro"
      )
    }
    create("minified") {
      initWith(getByName("release"))
      applicationIdSuffix = ".minified"
      versionNameSuffix = " (MINIFIED TEST)"
      signingConfig = signingConfigs.getByName("debug")
      matchingFallbacks.add("release")
    }
    debug {
      applicationIdSuffix = ".debug"
      versionNameSuffix = " (DEBUG)"
      matchingFallbacks.add("release")
      isDebuggable = true
    }
  }
  
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
  }
  
  buildFeatures {
    buildConfig = true
    compose = true
  }
  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1,MIT}"
    }
  }
  testOptions {
    packaging {
      resources {
        excludes += "META-INF/LICENSE.md"
        excludes += "META-INF/LICENSE-notice.md"
      }
    }
  }
  buildToolsVersion = "37.0.0"
  
  testOptions {
    unitTests.all {
      it.useJUnitPlatform()
      it.maxParallelForks = 4
    }
  }
}

java {
  toolchain {
    languageVersion = JavaLanguageVersion.of(25)
  }
}

dependencies {
  implementation(libs.androidx.navigation.compose)
  implementation(libs.material)
  
  implementation(libs.androidx.media3.ffmpeg.decoder)
  implementation(libs.compose.shimmer.android)
  
  implementation(libs.retrofit)
  implementation(libs.logging.interceptor)
  implementation(libs.okhttp)
  implementation(libs.androidx.browser)
  implementation(libs.androidx.collection)
  
  implementation(libs.coil.compose)
  implementation(libs.coil.svg)
  implementation(libs.hoko.blur)
  
  implementation(libs.androidx.paging.compose)
  
  implementation(libs.androidx.compose.material.icons.extended)
  
  implementation(libs.androidx.hilt.navigation.compose)
  implementation(libs.hilt.android)
  implementation(libs.androidx.media3.session)
  implementation(libs.androidx.media3.datasource.okhttp)
  implementation(libs.androidx.lifecycle.service)
  implementation(libs.androidx.lifecycle.process)
  
  ksp(libs.androidx.room.compiler)
  ksp(libs.hilt.android.compiler)
  ksp(libs.moshi.kotlin.codegen)
  
  implementation(libs.androidx.activity.compose)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.ui)
  implementation(libs.androidx.ui.graphics)
  implementation(libs.androidx.material3)
  
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.exoplayer.dash)
  implementation(libs.androidx.media3.exoplayer.hls)
  implementation(libs.androidx.media3.datasource)
  implementation(libs.androidx.media3.database)
  
  implementation(libs.timber)
  
  implementation(libs.androidx.glance)
  implementation(libs.androidx.glance.appwidget)
  implementation(libs.androidx.glance.material3)
  
  implementation(libs.acra.core)
  implementation(libs.acra.http)
  implementation(libs.acra.toast)
  
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  
  implementation(libs.converter.moshi)
  implementation(libs.moshi)
  implementation(libs.zip4j)
  
  debugImplementation(libs.androidx.ui.tooling)
  debugImplementation(libs.androidx.ui.test.manifest)
  
  testImplementation(libs.junit.jupiter)
  testImplementation(libs.mockk)
  testImplementation(libs.androidx.paging.testing)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.mockwebserver)
  testRuntimeOnly(libs.junit.platform.launcher)
  
  androidTestImplementation(libs.androidx.room.testing)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.rules)
  androidTestImplementation(libs.mockk.android)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.ui.test.junit4)
  androidTestImplementation(libs.hilt.android.testing)
  androidTestImplementation(libs.mockwebserver)
  androidTestImplementation(libs.okhttp.tls)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.glance.appwidget.testing)
  kspAndroidTest(libs.hilt.android.compiler)
}
