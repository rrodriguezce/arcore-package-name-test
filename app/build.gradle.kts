plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.prueba.arcore"
    compileSdk = 37

    defaultConfig {
        // Solo para diagnostico: -PappId=<otro paquete> instala la misma app con otro nombre de paquete.
        applicationId = providers.gradleProperty("appId").orNull ?: "com.prueba.arcore"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Unica dependencia: ARCore. Nada de SceneView, Compose ni CameraX, para que no haya otra cosa que culpar.
    implementation(libs.arcore)
}
