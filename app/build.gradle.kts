import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.HexFormat

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
}

val rehearsal = providers.gradleProperty("myclashRehearsal").orNull == "true"
val splitApks = providers.gradleProperty("myclashSplitApks").orNull == "true"
// release.py signs the unsigned outputs itself. Never read the local key in that flow.
val externalSigning = providers.gradleProperty("myclashExternalSigning").orNull == "true"

fun releaseCredentials(): Map<String, String>? {
    if (rehearsal || externalSigning) return null
    val names = setOf(
        "MYCLASH_STORE_FILE", "MYCLASH_KEY_ALIAS", "MYCLASH_STORE_PASSWORD",
        "MYCLASH_KEY_PASSWORD", "MYCLASH_CERT_SHA256",
    )
    val values = mutableMapOf<String, String>()
    for (name in names) {
        providers.environmentVariable(name).orNull?.let { values[name] = it }
    }
    if (values.isEmpty()) {
        val configPath = providers.environmentVariable("MYCLASH_SIGNING_FILE").orNull
        val config = configPath?.let { File(it) }
            ?: File(System.getProperty("user.home"), ".config/myclash-android/signing.properties")
        if (configPath == null && !config.exists()) return null
        require(config.isAbsolute && !config.canonicalFile.startsWith(rootDir.canonicalFile)) {
            "Use an absolute signing configuration path outside the project"
        }
        config.readLines().forEachIndexed { index, line ->
            if (line.isBlank() || line.trimStart().startsWith("#")) return@forEachIndexed
            val name = line.substringBefore('=')
            require('=' in line && name in names && name !in values) {
                "Invalid signing configuration at line ${index + 1}"
            }
            values[name] = line.substringAfter('=')
        }
    }
    val missing = names.filter { values[it].isNullOrEmpty() }
    require(missing.isEmpty()) { "Missing " + missing.joinToString() }
    return values
}

// Report broken local configuration on Release builds without blocking Debug or IDE sync.
val credentials = runCatching { releaseCredentials() }
val releaseKey = credentials.getOrNull()
val checkReleaseSigning by tasks.registering {
    val configError = credentials.exceptionOrNull()?.let { it.message ?: "Cannot load signing configuration" }
    val values = releaseKey
    val projectDirectory = rootDir.canonicalFile
    val skipSigning = rehearsal || externalSigning
    onlyIf { !skipSigning }
    doLast {
        if (configError != null) throw GradleException(configError)
        if (values == null) {
            logger.lifecycle("Release will be unsigned. See signing.properties.example for signing setup.")
            return@doLast
        }
        val store = File(values.getValue("MYCLASH_STORE_FILE"))
        require(store.isAbsolute && store.isFile && !store.canonicalFile.startsWith(projectDirectory)) {
            "Use an absolute keystore path outside the project"
        }
        val alias = values.getValue("MYCLASH_KEY_ALIAS")
        require(!alias.startsWith("-")) { "Invalid key alias" }
        val keys = KeyStore.getInstance(store, values.getValue("MYCLASH_STORE_PASSWORD").toCharArray())
        require(keys.entryInstanceOf(alias, KeyStore.PrivateKeyEntry::class.java)) { "Signing key alias not found" }
        val cert = keys.getCertificate(alias) as X509Certificate
        val pin = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(cert.encoded))
        require(pin == values.getValue("MYCLASH_CERT_SHA256").replace(":", "").trim().lowercase()) {
            "Unexpected signing certificate"
        }
        val identity = cert.subjectX500Principal.name.lowercase()
        require("android debug" !in identity && "myclash rehearsal" !in identity) {
            "Refusing development certificate"
        }
    }
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    dependsOn(checkReleaseSigning)
}

android {
    namespace = "com.xiaoxi.myclash"
    compileSdk = 35
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.xiaoxi.myclash"
        // Compose also ships 32-bit graphics libraries. Never advertise a device
        // ABI for which the Go engine and JNI bridge are missing.
        if (!splitApks) ndk { abiFilters += setOf("arm64-v8a", "x86_64") }
        minSdk = 26
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = providers.gradleProperty("myclashVersionCode").orNull?.toInt() ?: 1
        versionName = providers.gradleProperty("myclashVersionName").orNull ?: "0.1.0"
    }

    if (splitApks) {
        splits.abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = true
        }
    }

    val releaseSigning = releaseKey?.let { values ->
        signingConfigs.create("release") {
            storeFile = File(values.getValue("MYCLASH_STORE_FILE"))
            storePassword = values.getValue("MYCLASH_STORE_PASSWORD")
            keyAlias = values.getValue("MYCLASH_KEY_ALIAS")
            keyPassword = values.getValue("MYCLASH_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            signingConfig = releaseSigning
            if (rehearsal) applicationIdSuffix = ".rehearsal"
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        }
    }

    packaging {
        jniLibs {
            // Compress the Mihomo native library for direct APK distribution.
            useLegacyPackaging = true
            if (splitApks) excludes += setOf("**/armeabi-v7a/*.so", "**/x86/*.so")
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":common"))
    implementation(project(":service"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.junit)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
