plugins {
    id("org.jetbrains.kotlin.jvm") version "1.7.22"
}

repositories {
    mavenLocal()
    mavenCentral()
    gradlePluginPortal()
}

dependencies {
    implementation("com.google.code.gson:gson:2.8.6")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.14.3")
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml:2.14.3")
    implementation("org.yaml:snakeyaml:1.33")
    testImplementation("junit:junit:4.13.2")
}
