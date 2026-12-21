plugins {
    id("tachyon.java-conventions")
}

description = "Paper and Folia platform: Bukkit bindings of the standard library, event bridge, text service."

// JOML 1.10.9 from Paper has Java 8 type annotations on Java 1.2 class files.
// Ignore javac's dependency bytecode diagnostic here. Source warnings still fail the build.
tasks.withType<JavaCompile>().configureEach { options.compilerArgs.add("-Xlint:-classfile") }

dependencies {
    api(project(":tachyon-engine"))
    api(project(":tachyon-stdlib"))
    compileOnly(libs.paper.api)
    // Optional plugins: compiled against their real APIs, loaded only when installed.
    // The annotation jars come first: Mythic-Dist shades an older org.jetbrains.annotations.
    for (api in listOf(libs.jetbrains.annotations, libs.kotlin.stdlib, libs.nexo, libs.oraxen, libs.itemsadder.api,
            libs.packetevents.api, libs.packetevents.spigot, libs.mythic.dist,
            libs.worldguard.core, libs.worldguard.bukkit, libs.worldedit.core, libs.worldedit.bukkit, libs.griefprevention,
            libs.residence)) {
        compileOnly(api) { isTransitive = false }
    }
    testImplementation(libs.paper.api)
}
