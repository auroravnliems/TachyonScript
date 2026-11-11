plugins {
    id("tachyon.java-conventions")
}

description = "Paper and Folia platform: Bukkit bindings of the standard library, event bridge, text service."

dependencies {
    api(project(":tachyon-engine"))
    api(project(":tachyon-stdlib"))
    compileOnly(libs.paper.api)
    // Optional plugins: compiled against their real APIs, loaded only when installed.
    // The annotation jars come first: Mythic-Dist shades an older org.jetbrains.annotations.
    for (api in listOf(libs.jetbrains.annotations, libs.kotlin.stdlib, libs.nexo, libs.oraxen, libs.itemsadder.api,
            libs.packetevents.api, libs.packetevents.spigot, libs.mythic.dist)) {
        compileOnly(api) { isTransitive = false }
    }
    testImplementation(libs.paper.api)
}
