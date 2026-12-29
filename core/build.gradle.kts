plugins { id("org.jetbrains.kotlin.jvm") }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies { testImplementation(kotlin("test")) }
tasks.test {
    useJUnitPlatform()
    inputs.files("../app/src/main/AndroidManifest.xml", "../wear/src/main/AndroidManifest.xml")
}
