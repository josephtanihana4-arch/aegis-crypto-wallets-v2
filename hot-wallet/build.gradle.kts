plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.gms.google-services") apply false
}

val overrideAppId = (project.findProperty("overrideApplicationId") as? String)?.trim()?.takeIf { it.isNotEmpty() }
if (overrideAppId == null) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "com.aegis.hotwallet"
    compileSdk = 35

    defaultConfig {
        applicationId = overrideAppId ?: "com.aegis.hotwallet"
        minSdk = 26
        targetSdk = 35
        versionCode = 57
        versionName = "1.58.0"

        val defaultPmgKey = (System.getenv("PAYMEGATE_API_KEY") ?: "")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        val defaultCnKey = (System.getenv("CHANGENOW_API_KEY") ?: "")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        val defaultRelayUrl = (System.getenv("PAYMEGATE_RELAY_URL")
            ?: "https://aegis-paymegate-relay.aegis-wallet-relay.workers.dev")
            .trim()
            .trimEnd('/')
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "DEFAULT_PAYMEGATE_API_KEY", "\"$defaultPmgKey\"")
        buildConfigField("String", "DEFAULT_CHANGENOW_API_KEY", "\"$defaultCnKey\"")
        buildConfigField("String", "DEFAULT_PAYMEGATE_RELAY_URL", "\"$defaultRelayUrl\"")
        buildConfigField(
            "String",
            "CHANGENOW_WIDGET_URL",
            "\"https://changenow.io/embeds/exchange-widget/v2/widget.html?FAQ=false&amount=50&amountFiat=50&backgroundColor=0B0E14&darkMode=true&from=btc&fromFiat=usd&horizontal=false&isFiat=true&lang=en-US&locales=false&logo=true&primaryColor=00C26F&to=sol&toFiat=btc&toTheMoon=true\""
        )
        buildConfigField("String", "CHANGENOW_ONRAMP_URL", "\"https://changenow.io/buy/bitcoin\"")
        buildConfigField("String", "CHANGENOW_OFFRAMP_URL", "\"https://changenow.io/sell/bitcoin\"")
        buildConfigField("String", "MOONPAY_ONRAMP_URL", "\"https://buy.moonpay.com/v2/buy\"")
        buildConfigField("String", "MOONPAY_OFFRAMP_URL", "\"https://sell.moonpay.com/v2/sell\"")
        val defaultCmClientKey = (System.getenv("CROSSMINT_CLIENT_API_KEY") ?: "")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        val defaultCmServerKey = (System.getenv("CROSSMINT_SERVER_API_KEY") ?: "")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "DEFAULT_CROSSMINT_CLIENT_KEY", "\"$defaultCmClientKey\"")
        buildConfigField("String", "DEFAULT_CROSSMINT_SERVER_KEY", "\"$defaultCmServerKey\"")
    }

    signingConfigs {
        create("release") {
            storeFile = file(System.getenv("HOT_KEYSTORE_FILE") ?: "../keystore/hot-wallet-release.p12")
            storePassword = System.getenv("HOT_KEYSTORE_PASS") ?: ""
            keyAlias = System.getenv("HOT_KEY_ALIAS") ?: "aegis-hot"
            keyPassword = System.getenv("HOT_KEY_PASS") ?: ""
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*"
            )
        }
    }
}

dependencies {
    implementation(project(":crypto-core"))
    implementation(project(":ui-shared"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
