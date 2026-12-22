dependencyResolutionManagement {
    repositories {
        // Central first: :core must resolve where Google's Maven repo is unreachable.
        mavenCentral()
        google()
    }
}

rootProject.name = "Transcoder"
include(":core")
// :app needs the Android SDK; without it only :core is built.
if (System.getenv("ANDROID_HOME") != null || file("local.properties").exists()) include(":app")
