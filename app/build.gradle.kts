import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.github.skydoves.compose.hotswan.compiler")
}

android {
    namespace = "com.cerulite.music"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.cerulite.music"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        // 仅打包 arm64-v8a，与 release APK 文件名中的 ABI 标识保持一致
        ndk {
            abiFilters += "arm64-v8a"
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // 正式签名：根目录存在 signing.properties + release.keystore 时使用正式签名；
    // 否则 release 回退到 debug 签名（保证本地/CI 无密钥时也能产出可安装的 APK）。
    // 密钥文件由 CI 在构建时从 GitHub Secrets 生成，不随仓库提交。
    signingConfigs {
        val keystoreProps = rootProject.file("signing.properties")
        if (keystoreProps.exists()) {
            create("release") {
                val prop = Properties().apply {
                    keystoreProps.inputStream().use { load(it) }
                }
                storeFile = rootProject.file("release.keystore")
                storePassword = prop.getProperty("keystore.password")
                keyAlias = prop.getProperty("key.alias")
                keyPassword = prop.getProperty("key.password")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs["debug"]
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

// release APK 统一文件名：cerulitemusic-<versionName>-arm64-v8a-release.apk
val renameReleaseApk = tasks.register("renameReleaseApk") {
    doLast {
        val versionName = android.defaultConfig.versionName ?: "unknown"
        val apkName = "cerulitemusic-$versionName-arm64-v8a-release.apk"
        val outDir = layout.buildDirectory.dir("outputs/apk/release").get().asFile
        val apks = outDir.listFiles { file -> file.isFile && file.extension == "apk" }
        if (apks.isNullOrEmpty()) return@doLast
        apks.forEach { apk ->
            if (apk.name != apkName) {
                apk.copyTo(File(outDir, apkName), overwrite = true)
                apk.delete()
            }
        }
        // 同步更新 output-metadata.json，避免元数据仍指向旧文件名
        val metaFile = File(outDir, "output-metadata.json")
        if (metaFile.exists()) {
            val updated = metaFile.readText().replace(
                Regex("\"outputFile\"\\s*:\\s*\"[^\"]*\\.apk\""),
                "\"outputFile\": \"$apkName\"",
            )
            metaFile.writeText(updated)
        }
    }
}
tasks.configureEach {
    if (name == "assembleRelease") {
        finalizedBy(renameReleaseApk)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.9.4")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")

    val composeBom = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.activity:activity-compose")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.runtime:runtime-livedata")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("io.coil-kt:coil-svg:2.6.0")
    implementation("net.jthink:jaudiotagger:2.2.5")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("com.github.skydoves.compose.hotswan:preview:2.3.0")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
