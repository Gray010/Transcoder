// All build plugins share one classpath; AGP is added only when :app is included.
buildscript {
    repositories {
        mavenCentral()
        google()
    }
    dependencies {
        val kotlin = "2.1.21"
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:$kotlin")
        classpath("org.jetbrains.kotlin:kotlin-serialization:$kotlin")
        classpath("org.jetbrains.kotlin:compose-compiler-gradle-plugin:$kotlin")
        if (findProject(":app") != null) classpath("com.android.tools.build:gradle:8.9.3")
    }
}
