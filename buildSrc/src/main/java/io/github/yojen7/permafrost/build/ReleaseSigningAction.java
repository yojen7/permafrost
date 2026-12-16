package io.github.yojen7.permafrost.build;

import org.gradle.api.Action;
import org.gradle.api.GradleException;
import org.gradle.api.Task;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Runs on packageRelease and assembleRelease. Strings only, so the configuration cache can store it. */
public final class ReleaseSigningAction implements Action<Task> {
    private final String storePath;
    private final String storePassword;
    private final String keyAlias;
    private final String keyPassword;

    public ReleaseSigningAction(String storePath, String storePassword, String keyAlias, String keyPassword) {
        this.storePath = storePath == null ? "" : storePath;
        this.storePassword = storePassword == null ? "" : storePassword;
        this.keyAlias = keyAlias == null ? "" : keyAlias;
        this.keyPassword = keyPassword == null ? "" : keyPassword;
    }

    @Override
    public void execute(Task task) {
        List<String> missing = new ArrayList<String>();
        if (storePath.isEmpty() || !new File(storePath).isFile()) missing.add("storeFile");
        if (storePassword.isEmpty()) missing.add("storePassword");
        if (keyAlias.isEmpty()) missing.add("keyAlias");
        if (keyPassword.isEmpty()) missing.add("keyPassword");
        if (!missing.isEmpty()) {
            throw new GradleException(
                    "release signing is incomplete (" + String.join(", ", missing) + "). "
                            + "A release build needs keystore.properties or KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD.");
        }
    }
}
