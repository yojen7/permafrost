package io.github.yojen7.permafrost.build;

import org.gradle.api.Action;
import org.gradle.api.GradleException;
import org.gradle.api.Task;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Validate before signing. Store only presence flags for credentials in the action. */
public final class ReleaseSigningAction implements Action<Task> {
    private final String storePath;
    private final boolean storePasswordMissing;
    private final boolean keyAliasMissing;
    private final boolean keyPasswordMissing;

    public ReleaseSigningAction(String storePath, String storePassword, String keyAlias, String keyPassword) {
        this.storePath = storePath;
        this.storePasswordMissing = storePassword == null || storePassword.isBlank();
        this.keyAliasMissing = keyAlias == null || keyAlias.isBlank();
        this.keyPasswordMissing = keyPassword == null || keyPassword.isBlank();
    }

    @Override
    public void execute(Task task) {
        List<String> missing = new ArrayList<String>();
        if (storePath.isEmpty() || !new File(storePath).isFile()) missing.add("storeFile");
        if (storePasswordMissing) missing.add("storePassword");
        if (keyAliasMissing) missing.add("keyAlias");
        if (keyPasswordMissing) missing.add("keyPassword");
        if (!missing.isEmpty()) {
            throw new GradleException(
                    "release signing is incomplete (" + String.join(", ", missing) + "). "
                            + "A release build needs keystore.properties or KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD.");
        }
    }
}
