import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.sentry.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// 版の番号は main のコミットの数にする（開発と配布のルール 3章）。手で上げない
val commitCount: Int = providers.exec {
    commandLine("git", "rev-list", "--count", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.get().trim().toIntOrNull() ?: 1

android {
    namespace = "com.hilamalu.oshixcollector"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.hilamalu.oshixcollector"
        minSdk = 26
        targetSdk = 36
        versionCode = commitCount
        // メジャー・マイナーは手で決める。最後の桁はコミットの数
        versionName = "0.1.$commitCount"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 署名は行わない: build_apk.shがapp-release-unsigned.apkを自前のkeystoreで
            // zipalign+apksigner署名する設計のため、Gradle側では signingConfig を設定しない。
        }
        debug {
            isDebuggable = true
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }

    // Allow plain JVM unit tests to reference Android framework constants
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Export Room schema JSON to app/schemas so schema changes are tracked in Git.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Workaround for AGP 9.x: Android Studio invokes compile-only meta tasks
// (:app:testClasses / :app:unitTestClasses / :app:androidTestClasses) which no
// longer exist in AGP 9.x. Register no-op placeholders so syncs/builds from the
// IDE don't fail with "task 'xxx' not found in project ':app'".
listOf("testClasses", "unitTestClasses", "androidTestClasses").forEach { name ->
    if (tasks.findByName(name) == null) {
        tasks.register(name)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    // Room（ローカルメタデータ保存）
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Navigation
    implementation(libs.androidx.navigation.compose)

    // Coil（画像表示）
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // X APIクライアント / R2アップロード
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    // 認証情報・設定の保存
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.datastore.preferences)

    // Firebase（クラウドバックアップ: Firestore + Auth。設定画面で入力した値から
    // 実行時にFirebaseOptionsで初期化するため google-services.json は使わない）
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)

    // Google Sign-In（Credential Manager経由）
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
    implementation(libs.kotlinx.coroutines.play.services)

    // ML Kit（顔検出。オンデバイス・無料。Web版のBlazeFaceと同じ役割）
    implementation(libs.mlkit.face.detection)

    // WorkManager（推し通知のスケジューリング）
    implementation(libs.androidx.work.runtime.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// ──────────────────────────────────────────────────────────────
// Sentry（開発と配布のルール 6章）。DSN・組織・プロジェクトは gradle.properties に置く。
// 難読化の対応表を上げるトークン SENTRY_AUTH_TOKEN だけは、local.properties か環境変数（GitHub Actions では Secret）で渡す。
// 読む順は local.properties → 環境変数 → Gradle のプロパティ。DSN が空なら SDK を起動しない
// ──────────────────────────────────────────────────────────────
val sentryLocalProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun sentrySetting(name: String): String =
    (sentryLocalProps.getProperty(name) ?: System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty(name).orNull ?: "").trim()

val sentryDsn = sentrySetting("SENTRY_DSN")
val sentryUploadEnabled = listOf("SENTRY_AUTH_TOKEN", "SENTRY_ORG", "SENTRY_PROJECT").all { sentrySetting(it).isNotEmpty() }

// AndroidManifest.xml の Sentry の設定に値を入れる
androidComponents {
    onVariants { variant ->
        variant.manifestPlaceholders.put("sentryDsn", sentryDsn)
        variant.manifestPlaceholders.put("sentryAutoInit", sentryDsn.isNotEmpty().toString())
        variant.manifestPlaceholders.put("sentryEnvironment", variant.buildType ?: "release")
    }
}

dependencies {
    implementation(libs.sentry.android)
}

// 難読化の対応表とソースは、上げる先がそろっているときだけ上げる（そろっていないとソースをまとめるタスクが失敗する）。
// 通信や画面移動の計測はビルドが遅くなるので切る。要るアプリだけ有効にする
sentry {
    includeProguardMapping.set(true)
    autoUploadProguardMapping.set(sentryUploadEnabled)
    includeSourceContext.set(sentryUploadEnabled)
    autoUploadSourceContext.set(sentryUploadEnabled)
    if (sentryUploadEnabled) {
        authToken.set(sentrySetting("SENTRY_AUTH_TOKEN"))
        org.set(sentrySetting("SENTRY_ORG"))
        projectName.set(sentrySetting("SENTRY_PROJECT"))
    }
    uploadNativeSymbols.set(false)
    includeNativeSources.set(false)
    tracingInstrumentation {
        enabled.set(false)
    }
}
