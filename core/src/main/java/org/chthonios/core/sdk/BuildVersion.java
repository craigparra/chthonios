package org.chthonios.core.sdk;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.info.GitProperties;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.VERSIONS_DEPLOY_IMAGE;

/**
 * The version of the running component, as shown in the startup banner and by the CLI.
 *
 * @since 1.0.0
 */
@Component
public class BuildVersion {

    private final String version;

    /**
     * @param build       from META-INF/build-info.properties, written by the Maven build; absent when run from
     *                    IDE-compiled classes
     * @param git         from git.properties, written by the Maven build; absent without one
     * @param deployImage the deployed image, possibly empty
     */
    public BuildVersion(ObjectProvider<BuildProperties> build, ObjectProvider<GitProperties> git,
                        @Value(VERSIONS_DEPLOY_IMAGE) String deployImage) {
        this.version = describe(build.getIfAvailable(), git.getIfAvailable(), deployImage);
    }

    /**
     * The Maven build's version with its git commit as build metadata ({@code v0.0.0-RC+57e0b06},
     * {@code +57e0b06.dirty} for uncommitted changes); otherwise the deployed image's tag
     * ({@code X_CHTH_VERSION_DEPLOY_IMAGE}); otherwise {@code development}.
     */
    static String describe(BuildProperties build, GitProperties git, String deployImage) {
        if (build != null && StringUtils.isNotEmpty(build.getVersion())) {
            if (git == null || StringUtils.isEmpty(git.getShortCommitId())) {
                return build.getVersion();
            }
            if (!build.getVersion().contains("-")) return "v" + build.getVersion();
            return "v" + build.getVersion() + "+" + git.getShortCommitId() + ("true".equals(git.get("dirty")) ? ".dirty" : "");
        }
        var version = StringUtils.substringAfterLast(deployImage, ":");
        return StringUtils.isNotEmpty(version) ? version : "development";
    }

    @Override
    public String toString() {
        return version;
    }
}
