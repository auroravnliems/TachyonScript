package dev.tachyonscript.gradle;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.VersionCatalog;
import org.gradle.api.artifacts.VersionCatalogsExtension;
import org.gradle.api.plugins.JavaLibraryPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.testing.Test;
import org.gradle.api.tasks.testing.logging.TestExceptionFormat;
import org.gradle.api.tasks.testing.logging.TestLogEvent;
import org.gradle.jvm.toolchain.JavaLanguageVersion;

import java.util.LinkedHashMap;
import java.util.List;

/**
 * Shared configuration for every TachyonScript Java module.
 *
 * <p>Written as a plain Java plugin (instead of a Kotlin precompiled script plugin) so that
 * the build does not need the kotlin-dsl toolchain.
 */
public final class JavaConventionsPlugin implements Plugin<Project> {

    @Override
    public void apply(Project project) {
        project.getPluginManager().apply(JavaLibraryPlugin.class);

        JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
        java.getToolchain().getLanguageVersion().set(JavaLanguageVersion.of(25));
        java.withSourcesJar();

        // Only modules that load Paper 26.3 require Java 25. Keep the standalone CLI and engine on 21.
        int release = switch (project.getName()) {
            case "tachyon-platform-paper", "tachyon-plugin", "tachyon-integration", "tachyon-benchmarks",
                 "tachyon-playground" -> 25;
            default -> 21;
        };

        project.getTasks().withType(JavaCompile.class).configureEach(compile -> {
            compile.getOptions().getRelease().set(release);
            compile.getOptions().setEncoding("UTF-8");
            // All lints on and warnings fatal: the code base must stay warning-free.
            // 'serial' is irrelevant (nothing is Java-serialized) and 'processing'
            // only reports annotation processors that claim no annotations (JMH).
            compile.getOptions().getCompilerArgs().addAll(List.of(
                    "-Xlint:all,-serial,-processing",
                    "-Werror",
                    "-parameters"));
        });

        project.getTasks().withType(Jar.class).configureEach(jar -> {
            // Reproducible archives: same inputs, same bytes.
            jar.setPreserveFileTimestamps(false);
            jar.setReproducibleFileOrder(true);
            // Map.of can iterate in a different order in another Gradle daemon.
            var attributes = new LinkedHashMap<String, String>();
            attributes.put("Implementation-Title", project.getName());
            attributes.put("Implementation-Version", String.valueOf(project.getVersion()));
            jar.getManifest().attributes(attributes);
        });

        VersionCatalog libs = project.getExtensions().getByType(VersionCatalogsExtension.class).named("libs");
        project.getDependencies().add("testImplementation",
                project.getDependencies().platform(libs.findLibrary("junit-bom").orElseThrow().get()));
        project.getDependencies().add("testImplementation", libs.findLibrary("junit-jupiter").orElseThrow().get());
        project.getDependencies().add("testRuntimeOnly", libs.findLibrary("junit-platform-launcher").orElseThrow().get());

        project.getTasks().withType(Test.class).configureEach(test -> {
            test.useJUnitPlatform();
            test.setMaxHeapSize("1g");
            test.systemProperty("file.encoding", "UTF-8");
            test.testLogging(logging -> {
                logging.events(TestLogEvent.FAILED, TestLogEvent.SKIPPED);
                logging.setExceptionFormat(TestExceptionFormat.FULL);
                logging.setShowStandardStreams(false);
            });
        });
    }
}
