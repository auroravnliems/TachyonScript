plugins {
    id("tachyon.java-conventions")
    application
}

description = "Web service that reports what a Paper server would say when it loads a script."

dependencies {
    implementation(project(":tachyon-platform-paper"))
    implementation(project(":tachyon-cli"))
    // Adventure parses the message templates; a server provides it, this service brings its own.
    implementation(libs.paper.api)
}

application {
    mainClass = "dev.tachyonscript.playground.PlaygroundServer"
    applicationName = "tys-playground"
}

// The corpus that tachyon-integration/parity.py loads on real servers (docs/playground.md).
tasks.register<JavaExec>("parityCases") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "dev.tachyonscript.playground.ParityCorpus"
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
    args(rootDir, rootDir.resolve(providers.gradleProperty("tachyon.wiki").getOrElse("../wiki")),
        file("src/test/resources/parity/cases.json"))
}
