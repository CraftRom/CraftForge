import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// CI передає версію з тега; локально — запасні значення.
val appVersionCode = providers.gradleProperty("ciVersionCode").orNull?.toIntOrNull() ?: 500
val appVersionName = providers.gradleProperty("ciVersionName").orNull ?: "0.0.5-dev"

// Підпис: спершу змінні середовища (секрети CI), потім key/release.properties.
val releaseProperties = Properties()
val releasePropertiesFile = rootProject.file("key/release.properties")
if (releasePropertiesFile.exists()) {
    releasePropertiesFile.inputStream().use(releaseProperties::load)
}

fun releaseSecret(envName: String, propertyName: String): String? =
    (System.getenv(envName) ?: releaseProperties.getProperty(propertyName))?.trim()?.takeIf { it.isNotEmpty() }

val releaseStoreFile = releaseSecret("RELEASE_STORE_FILE", "storeFile")?.let(rootProject::file)
val releaseStorePassword = releaseSecret("RELEASE_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = releaseSecret("RELEASE_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = releaseSecret("RELEASE_KEY_PASSWORD", "keyPassword")
val hasReleaseSigning = releaseStoreFile?.exists() == true &&
    releaseStorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null
if (!hasReleaseSigning) {
    logger.warn("CraftForge: release keystore is not configured — release builds use the DEBUG key.")
}

android {
    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    namespace = "com.craftforge.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.craftforge.app"
        minSdk = 31
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"

            isJniDebuggable = true

            isMinifyEnabled = false
        }
        create("debug-local") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
        }

        release {
            applicationIdSuffix = ".release"

            // Без ключа — debug-підпис, інакше APK не встановиться.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")

            isMinifyEnabled = true
            isShrinkResources = true

            proguardFiles(
                    getDefaultProguardFile("proguard-android-optimize.txt"),
                    "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    androidResources {
        // Мови застосунку з values-* потрапляють у системні налаштування (Android 13+).
        generateLocaleConfig = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }
    lint {
        // Нові попередження зупиняють збірку, старі перелічено у файлі.
        baseline = file("lint-baseline.xml")
        warningsAsErrors = true
        // Нові версії бібліотек і Android виходять і без змін у коді, тож лише нагадуємо про них.
        informational += listOf("OldTargetApi", "AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            // Рідкісну помилку в CI інакше не розібрати: журнал показував би лише верхній рядок стека.
            all { it.testLogging.exceptionFormat = TestExceptionFormat.FULL }
        }
    }
}

kotlin {
    compilerOptions {
        // Помилки в runCatching тут пропускаємо свідомо, і перевірка давала б лише шум.
        freeCompilerArgs.add("-Xreturn-value-checker=disable")
    }
}

tasks.register<Copy>("copyReleaseApk") {
    description = "Збирає release APK і кладе його в release/ з версією в назві."
    dependsOn("assembleRelease")
    from(layout.buildDirectory.file("outputs/apk/release/app-release.apk"))
    into(rootProject.layout.projectDirectory.dir("release"))
    rename { "CraftForge-$appVersionName.apk" }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
