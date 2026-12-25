plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

val nativeAbis = listOf("arm64-v8a", "x86_64")

android {
    namespace = "com.myclash.android.core"
    compileSdk = 35
    ndkVersion = "29.0.14206865"

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            abiFilters += nativeAbis
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=none")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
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
}

dependencies {
    api(project(":common"))
    implementation(libs.androidx.core.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

val buildGoCoreArchives by tasks.registering(Exec::class) {
    val script = rootProject.file("scripts/build-go-android.sh")
    val patch = rootProject.file("patches/pidfd_linux_android_disabled.go")
    inputs.files(rootProject.file("scripts/stage-mihomo.sh"), rootProject.file("patches/system_dns.go"))
    workingDir = rootProject.projectDir
    inputs.files(script, patch, fileTree("src/main/golang") {
        include("**/*.go", "**/*.h", "**/*.c", "go.mod", "go.sum")
        exclude("**/*_test.go")
    }).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.property("abis", nativeAbis)
    inputs.property("ndkVersion", android.ndkVersion.orEmpty())
    inputs.property("ndkOverride", providers.environmentVariable("ANDROID_NDK_HOME").orElse(""))
    inputs.property("goVersion", providers.exec {
        workingDir = file("src/main/golang")
        commandLine("bash", "-c", "PATH=/opt/homebrew/bin:/usr/local/bin:\$PATH go env GOVERSION")
    }.standardOutput.asText.map { it.trim() })
    nativeAbis.forEach { abi ->
        outputs.file("src/main/jniLibs/$abi/libmyclash.so")
        outputs.file("build-go/$abi/libmyclash.h")
    }
    environment("ABIS", nativeAbis.joinToString(" "))
    environment("NDK_VERSION", android.ndkVersion.orEmpty())
    environment("ANDROID_HOME", androidComponents.sdkComponents.sdkDirectory.get().asFile)
    commandLine("bash", script)
}

tasks.matching {
    it.name.startsWith("configureCMake") ||
        it.name.startsWith("buildCMake") ||
        it.name.startsWith("merge") && it.name.endsWith("JniLibFolders")
}.configureEach {
    dependsOn(buildGoCoreArchives)
}
