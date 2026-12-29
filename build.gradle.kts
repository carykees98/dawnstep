plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.jvm") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("com.google.devtools.ksp") version "2.3.16" apply false
}

tasks.register<Exec>("dawnstepCheck") {
    group = "verification"
    description = "Runs every test: the logic tests here, then the rest on emulators with ./check. Never touches your phone or watch."
    // Gradle does the building, so that the script doesn't have to start a second Gradle in the same project.
    dependsOn(":core:test")
    for (app in listOf(":app", ":wear")) dependsOn("$app:lintDebug", "$app:assembleDebug", "$app:assembleDebugAndroidTest")
    commandLine("python3", "-u", "check")
    environment("DAWNSTEP_BUILT", "1")
}
