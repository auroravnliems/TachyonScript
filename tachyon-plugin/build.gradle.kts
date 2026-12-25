plugins {
    id("tachyon.java-conventions")
    id("com.gradleup.shadow") version "9.6.1"
}

description = "The TachyonScript Paper plugin."

// Compile-time stand-ins for optional plugin APIs (PlaceholderAPI). They are never packaged:
// on a server the real classes are used, and only when the plugin is installed.
sourceSets {
    create("stubs")
}

dependencies {
    implementation(project(":tachyon-platform-paper"))
    implementation(libs.bstats.bukkit)
    compileOnly(libs.paper.api)
    compileOnly(sourceSets["stubs"].output)
    "stubsCompileOnly"(libs.paper.api)
    testImplementation(libs.paper.api)
}

tasks.processResources {
    val version = project.version.toString()
    inputs.property("version", version)
    filesMatching("plugin.yml") {
        expand("version" to version)
    }
}

// Keep the established artifact name. The bundled libraries, ASM (bytecode backend) and bStats,
// are relocated so that other plugins' versions cannot collide with them.
tasks.jar { enabled = false; dependsOn(tasks.shadowJar) }
tasks.shadowJar {
    archiveBaseName = "TachyonScript"
    archiveClassifier = ""
    relocate("org.objectweb.asm", "dev.tachyonscript.internal.asm")
    relocate("org.bstats", "dev.tachyonscript.internal.bstats")
    mergeServiceFiles()
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "module-info.class", "META-INF/versions/*/module-info.class")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    filesMatching("META-INF/services/**") { duplicatesStrategy = DuplicatesStrategy.INCLUDE }
}
tasks.assemble { dependsOn(tasks.shadowJar) }
