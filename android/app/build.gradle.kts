// Un solo APK: el servidor Node corre dentro de la app, la interfaz es un WebView
// contra 127.0.0.1 y un servicio en primer plano lo mantiene vivo.
//
// El runtime (binario de Node para Android + bundle del servidor) no se versiona:
// scripts/android/stage-runtime.mjs lo deja en src/main/assets/runtime.tar.
plugins {
    id("com.android.application")
}

android {
    namespace = "dev.agente.phone"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.agente.phone"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // el runtime se sirve desde assets, no como librería nativa
        jniLibs.useLegacyPackaging = false
    }
}
