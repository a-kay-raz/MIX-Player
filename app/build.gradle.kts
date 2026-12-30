import com.android.build.api.variant.FilterConfiguration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose.compiler)
  alias(libs.plugins.kotlinx.serialization)
  alias(libs.plugins.ksp)
  alias(libs.plugins.room)
}

android {
  namespace = "xyz.mpv.rex"
  compileSdk = 36

  defaultConfig {
    applicationId = "xyz.mpv.rex.tg"
    minSdk = 26
    targetSdk = 36
    versionCode = 220
    versionName = "6.2.0"

    vectorDrawables {
      useSupportLibrary = true
    }

    buildConfigField("String", "GIT_SHA", "\"${getCommitSha()}\"")
    buildConfigField("int", "GIT_COUNT", getCommitCount())
    // Fork (REX TG): upstream updater points at mpvRex/REX-Player releases,
    // which are a different package; updates come from the fork repo instead.
    buildConfigField("boolean", "ENABLE_UPDATE_FEATURE", "false")
    buildConfigField("boolean", "SCOPED_STORAGE_ONLY", "false")
    buildConfigField("boolean", "IS_PREVIEW", "false")
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = false
  }

  splits {
    abi {
      isEnable = true
      reset()
      include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
      isUniversalApk = true
    }
  }

  signingConfigs {
    create("release") {
      if (project.hasProperty("releaseKeyStore")) {
        storeFile = file(project.property("releaseKeyStore") as String)
        storePassword = project.property("releaseKeyStorePassword") as String
        keyAlias = project.property("releaseKeyAlias") as String
        keyPassword = project.property("releaseKeyPassword") as String
      }
    }
  }

  buildTypes {
    named("release") {
      if (project.hasProperty("releaseKeyStore")) {
        signingConfig = signingConfigs.getByName("release")
      }
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro"
      )
      ndk {
        debugSymbolLevel = "none"
      }
    }

    create("preview") {
      initWith(getByName("release"))
      signingConfig = null
      applicationIdSuffix = ".preview"
      versionNameSuffix = "-${getCommitCount()}"
      buildConfigField("boolean", "IS_PREVIEW", "true")
    }

    // TEMPORARY (animation work): release-like runtime without the R8 / resource-shrink cost.
    //
    // Debug builds are JIT-only and make transitions look worse than they are, which hides
    // the thing being evaluated. This variant is non-debuggable (so the installer AOT-compiles
    // it like release) but skips minification and shrinking, so `installPerf` costs about as
    // much as `installDebug` instead of the full release build.
    //
    // Drawback: no debugging, no attach, no Compose inspection. Use it to judge feel only.
    // Revert this block once the animation work lands.
    create("perf") {
      initWith(getByName("release"))
      signingConfig = signingConfigs.getByName("release")
      isDebuggable = false
      isMinifyEnabled = false
      isShrinkResources = false
      applicationIdSuffix = ".perf"
      versionNameSuffix = "-${getCommitCount()}"
      matchingFallbacks += listOf("release")
      // AGP attaches `lintVital<Variant>` to every non-debuggable variant on the assumption
      // it might ship. This one never does, and the analyse task took 28 minutes cold.
      lint {
        checkReleaseBuilds = false
      }
    }

    named("debug") {
      applicationIdSuffix = ".debug"
      versionNameSuffix = "-${getCommitCount()}"
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  testOptions {
    unitTests {
      isReturnDefaultValues = true
    }
  }

  buildFeatures {
    compose = true
    viewBinding = true
    buildConfig = true
    aidl = true
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
      excludes += "META-INF/DEPENDENCIES"
      excludes += "META-INF/LICENSE*"
      excludes += "META-INF/NOTICE*"
      excludes += "META-INF/*.kotlin_module"
      excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
      // BouncyCastle picnic (post-quantum) parameter files arrive with
      // smbj; nothing in the app or SMB uses the picnic algorithm, and
      // the three lowmc properties cost ~1.2 MB in the APK.
      excludes += "org/bouncycastle/pqc/crypto/picnic/*.bin.properties"
    }
    jniLibs {
      useLegacyPackaging = true
    }
  }

  @Suppress("UnstableApiUsage")
  androidResources {
    generateLocaleConfig = true
  }
}

androidComponents {
  val abiCodes = mapOf(
    "armeabi-v7a" to 1,
    "arm64-v8a" to 2,
    "x86" to 3,
    "x86_64" to 4
  )

  onVariants { variant ->
    variant.outputs.forEach { output ->
      val abi = output.filters
        .find { it.filterType == FilterConfiguration.FilterType.ABI }
        ?.identifier

      output.versionCode.set(
        (output.versionCode.orNull ?: 0) * 10 + (abiCodes[abi] ?: 0)
      )
    }
  }
}

kotlin {
  compilerOptions {
    freeCompilerArgs.addAll(
      "-opt-in=com.google.accompanist.permissions.ExperimentalPermissionsApi",
      "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api"
    )
    jvmTarget.set(JvmTarget.JVM_17)
  }
}

composeCompiler {
  // Source information only feeds layout-inspector tooling; dropping it
  // keeps those strings out of the shipped dex.
  includeSourceInformation = false
}

room {
  schemaDirectory("$projectDir/schemas")
}

dependencies {
  implementation(libs.splashScreen)
  implementation(libs.androidx.activity.compose)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.ui)
  implementation(libs.androidx.ui.graphics)
  implementation(libs.androidx.material3.android)
  implementation(libs.com.google.android.material)
  implementation(libs.androidx.compose.material)
  implementation(libs.androidx.ui.tooling.preview)
  debugImplementation(libs.androidx.ui.tooling)
  implementation(libs.bundles.compose.navigation3)
  implementation(libs.androidx.appcompat)
  implementation(libs.androidx.compose.constraintlayout)
  implementation("androidx.preference:preference-ktx:1.2.1")
  implementation("androidx.constraintlayout:constraintlayout:2.2.0")
  implementation(libs.androidx.material3.icons.extended)
  implementation(libs.androidx.compose.animation.graphics)
  implementation(libs.mediasession)
  implementation(libs.androidx.documentfile)
  implementation(libs.saveable)

  implementation(platform(libs.koin.bom))
  implementation(libs.bundles.koin)

  implementation(libs.seeker)
  implementation(libs.compose.prefs)

  implementation(libs.accompanist.permissions)

  implementation(libs.room.runtime)
  ksp(libs.room.compiler)
  implementation(libs.room.ktx)

  implementation(libs.kotlinx.immutable.collections)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.okhttp)

  implementation(libs.truetype.parser)
  implementation(libs.fsaf)
  implementation(libs.mediainfo.lib)
  implementation(libs.mpv.lib)
  implementation(libs.tdlib.core)
  implementation(libs.tdlib.ktx)
  implementation(libs.kotlinx.coroutines.android)

  // CS3: vendored CloudStream runtime AAR (GPL-3.0, see
  // app/src/main/kotlin/com/lagradost) + the libraries plugins link against.
  // OkHttp is already 5.3.2 above, the version NiceHttp 0.4.18 was built for.
  implementation(files("libs/cloudstream-runtime-api-4.8.0-3496e5f.aar"))
  implementation(libs.jackson.module.kotlin)
  implementation(libs.jsoup)
  implementation(libs.kotlinx.datetime)
  // NiceHttp drags in the desktop org.json:json jar as a runtime dep.
  // Android already ships org.json in the boot classpath, which shadows
  // the bundled copy at runtime; worse, R8 treats the bundled jar as
  // program code and inlines its internals (JSONArray.myArrayList) into
  // our callers, which then die with NoSuchFieldError against Android's
  // JSONArray. Exclude it so only the platform org.json is ever used.
  implementation("com.github.Blatzar:NiceHttp:0.4.18") {
    exclude(group = "org.json", module = "json")
  }
  implementation(libs.ksoup.jvm)
  implementation(libs.conscrypt.android)
  implementation(libs.rhino)
  // Host libraries the runtime AAR (and plugins) look up by name at
  // runtime; missing any one dies with NoClassDefFoundError on the
  // phone (cryptography was the first). Set matches the proven
  // StremBox/Avio host; tmdb-java also brings retrofit2 + gson,
  // ktor-http brings ktor-utils/io + atomicfu.
  implementation(libs.cryptography.core)
  implementation(libs.cryptography.provider.optimal)
  implementation(libs.tmdb.java)
  implementation(libs.ktor.http)
  implementation(libs.ktor.client.android)
  implementation("com.github.teamnewpipe:NewPipeExtractor:v0.26.3") {
    // Its rhino-engine conflicts with the rhino 1.8.1 above.
    exclude(group = "org.mozilla", module = "rhino-engine")
  }
  implementation("me.xdrop:fuzzywuzzy:1.4.0")
  implementation(kotlin("reflect"))

  // Network protocol libraries
  implementation(libs.smbj)
  implementation(libs.commons.net)
  implementation(libs.sardine.android) {
    exclude(group = "xpp3", module = "xpp3")
  }
  implementation(libs.nanohttpd)
  implementation(libs.lazycolumnscrollbar)
  implementation(libs.reorderable)
  implementation(libs.compose.markdown)

  // Unit Testing
  testImplementation(libs.junit)
  testImplementation(libs.mockk)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.turbine)
  // Real org.json implementation for JVM unit tests (the Android stub returns null).
  testImplementation(libs.org.json)
}

/* ---------------- libc++ debug strip ---------------- */

// Every bundled .so ships stripped except libc++_shared.so, which
// carries ~7.9 MB of .debug_* / .symtab data the phone never uses
// (9.29 MB raw, ~2.35 MB in the APK; stripped it is 1.37 MB raw,
// ~0.45 MB packed, dynamic symbols untouched). The build does not
// strip it as shipped, so strip the merged
// native libs with the NDK's llvm-strip before packaging.
val stripLibcppDebug = tasks.register("stripLibcppDebug") {
  notCompatibleWithConfigurationCache("strips merged native libs in place")
  dependsOn("mergeReleaseNativeLibs")
  doLast {
    val sdkRoots = listOfNotNull(
      System.getenv("ANDROID_NDK_HOME"),
      System.getenv("ANDROID_HOME"),
      System.getenv("ANDROID_SDK_ROOT"),
      "/usr/local/lib/android/sdk",
      "${System.getProperty("user.home")}/Android/Sdk"
    ).map { File(it) }.filter { it.isDirectory }
    // NDK layout: <sdk>/ndk/<version>/toolchains/llvm/prebuilt/<host>/bin/llvm-strip
    // (ANDROID_NDK_HOME points at the <version> dir itself).
    val stripTool = sdkRoots.asSequence()
      .flatMap { root ->
        sequenceOf(root) +
          (File(root, "ndk").listFiles()?.toList() ?: emptyList()).asSequence()
      }
      .filter { it.isDirectory }
      .flatMap { ndkDir ->
        val prebuilt = File(ndkDir, "toolchains/llvm/prebuilt")
        (prebuilt.listFiles()?.toList() ?: emptyList()).asSequence()
          .map { host -> File(host, "bin/llvm-strip") }
      }
      .firstOrNull { it.isFile && it.canExecute() }
      ?: File("/usr/bin/llvm-strip").takeIf { it.canExecute() }
      ?: throw GradleException("llvm-strip not found under Android SDK/NDK; cannot strip libc++_shared.so")

    val intermediates = layout.buildDirectory.dir("intermediates").get().asFile
    val targets = intermediates.walkTopDown()
      .filter {
        it.isFile && it.name == "libc++_shared.so" &&
          (it.path.contains("merged_native_libs") || it.path.contains("stripped_native_libs"))
      }
      .toList()
    if (targets.isEmpty()) {
      throw GradleException("libc++_shared.so not found in merged native libs")
    }
    targets.forEach { so ->
      val before = so.length()
      val proc = ProcessBuilder(
        stripTool.absolutePath, "--strip-debug", "--strip-unneeded", so.absolutePath
      ).redirectErrorStream(true).start()
      val output = proc.inputStream.readBytes().decodeToString()
      if (proc.waitFor() != 0) {
        throw GradleException("llvm-strip failed on $so: $output")
      }
      logger.lifecycle("Stripped ${so.path}: $before -> ${so.length()} bytes")
    }
  }
}

tasks.configureEach {
  if (name == "stripReleaseDebugSymbols" || name == "packageRelease") {
    dependsOn(stripLibcppDebug)
  }
}

/* ---------------- Git helpers ---------------- */

fun getCommitCount(): String =
  providers.exec {
    commandLine("git", "rev-list", "--count", "HEAD")
  }.standardOutput.asText.get().trim().ifEmpty { "0" }

fun getCommitSha(): String =
  providers.exec {
    commandLine("git", "rev-parse", "--short", "HEAD")
  }.standardOutput.asText.get().trim().ifEmpty { "unknown" }
