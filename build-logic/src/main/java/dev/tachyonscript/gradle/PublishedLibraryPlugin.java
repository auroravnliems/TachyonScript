package dev.tachyonscript.gradle;

import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.publish.PublishingExtension;
import org.gradle.api.publish.maven.MavenPublication;
import org.gradle.api.publish.maven.plugins.MavenPublishPlugin;
import org.gradle.api.publish.maven.tasks.PublishToMavenRepository;

import java.io.File;

/**
 * A module that addons compile against. {@code ./gradlew publish -Ptachyon.repository=<folder>} adds this version to a
 * folder that keeps all of them; https://repo.asgmc.net/releases is a copy of that folder.
 */
public final class PublishedLibraryPlugin implements Plugin<Project> {
    /** The domain of the repository. The Java packages have another name, and stay as they are. */
    private static final String GROUP = "net.asgmc.tachyonscript";

    @Override
    public void apply(Project project) {
        project.getPluginManager().apply(JavaConventionsPlugin.class);
        project.getPluginManager().apply(MavenPublishPlugin.class);
        File folder = project.getRootProject().file(project.getProviders().gradleProperty("tachyon.repository").getOrElse("build/repository"));

        PublishingExtension publishing = project.getExtensions().getByType(PublishingExtension.class);
        publishing.getRepositories().maven(repository -> repository.setUrl(folder));
        publishing.getPublications().create("library", MavenPublication.class, publication -> {
            publication.from(project.getComponents().getByName("java"));
            publication.setGroupId(GROUP);
            publication.pom(pom -> {
                pom.getName().set(project.getName());
                pom.getDescription().set(project.provider(project::getDescription));
                pom.getUrl().set("https://github.com/auroravnliems/TachyonScript");
                pom.licenses(licenses -> licenses.license(license -> {
                    license.getName().set("GNU General Public License, version 2");
                    license.getUrl().set("https://www.gnu.org/licenses/old-licenses/gpl-2.0.html");
                }));
                pom.scm(scm -> scm.getUrl().set("https://github.com/auroravnliems/TachyonScript"));
            });
        });

        File published = new File(folder, GROUP.replace('.', '/') + "/" + project.getName() + "/" + project.getVersion());
        project.getTasks().withType(PublishToMavenRepository.class).configureEach(task -> task.doFirst(ignored -> {
            // Build tools never download a version again, so a changed one would reach nobody who already has it.
            if (published.exists()) throw new GradleException(published + " exists: raise the version instead of replacing it.");
        }));
    }
}
