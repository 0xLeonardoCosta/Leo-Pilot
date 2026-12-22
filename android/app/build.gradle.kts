import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Chave da DJI: variável de ambiente DJI_API_KEY (segredo do GitHub Actions) ou local.properties.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
// .trim(): ao colar a chave no GitHub costuma vir um espaço/quebra de linha junto, e a DJI recusa
val djiApiKey: String = (System.getenv("DJI_API_KEY")?.takeIf { it.isNotBlank() } ?: localProps.getProperty("DJI_API_KEY") ?: "COLOQUE_A_CHAVE_DJI").trim()

android {
    namespace = "com.leopilot.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.leopilot.app"
        minSdk = 26
        targetSdk = 33
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.1.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
        manifestPlaceholders["DJI_API_KEY"] = djiApiKey
        buildConfigField("boolean", "HAS_DJI_KEY", (djiApiKey != "COLOQUE_A_CHAVE_DJI").toString())
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // Assinatura: certificado privado, guardado só nos segredos do GitHub (KEYSTORE_BASE64 e
    // KEYSTORE_PASSWORD). Sem eles vale o certificado antigo, que é público e será aposentado.
    val privateKeystore = System.getenv("KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
    signingConfigs {
        create("leo") {
            storeFile = if (privateKeystore != null) file(privateKeystore) else file("leopilot.keystore")
            storePassword = if (privateKeystore != null) System.getenv("KEYSTORE_PASSWORD") else "leopilot"
            keyAlias = "leopilot"
            keyPassword = storePassword
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("leo") }
        // versão distribuída: não depurável (os dados internos não abrem pelo USB)
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("leo")
        }
    }
    lint { checkReleaseBuilds = false }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        jniLibs {
            useLegacyPackaging = true // o SDK da DJI exige as .so extraídas
            keepDebugSymbols += listOf("*/*/*.so") // não remover símbolos das bibliotecas da DJI
            pickFirsts += listOf("lib/*/libc++_shared.so")
        }
        resources {
            excludes += listOf("META-INF/rxjava.properties", "META-INF/*.kotlin_module")
        }
    }

    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    // DJI Mobile SDK v5
    implementation("com.dji:dji-sdk-v5-aircraft:5.21.0")
    compileOnly("com.dji:dji-sdk-v5-aircraft-provided:5.21.0")
    runtimeOnly("com.dji:dji-sdk-v5-networkImp:5.21.0")
    // Dependências que o SDK da DJI usa mas não traz junto (o app de exemplo da DJI declara à parte)
    implementation("com.iqiyi.xcrash:xcrash-android-lib:3.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.6")
    implementation("androidx.documentfile:documentfile:1.0.1")

    // Interface
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Ponte segura do planejador (WebMessageListener)
    implementation("androidx.webkit:webkit:1.12.1")

    // Mapa com cache offline
    implementation("org.osmdroid:osmdroid-android:6.1.20")

    // Login Google (Drive)
    implementation("com.google.android.gms:play-services-auth:21.3.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
